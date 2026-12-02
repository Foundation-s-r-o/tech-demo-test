package sk.foundation.techdemo.auditlog;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import lombok.RequiredArgsConstructor;

import sk.foundation.techdemo.infrastructure.web.ClientAddress;
import sk.foundation.techdemo.infrastructure.web.TraceContextFilter;

/**
 * Tamper-evident row-change audit log with a SHA-256 hash chain — the application-layer
 * replacement for the PostgreSQL audit trigger + pgcrypto chain. Each entry stores the previous
 * chain hash and {@code rowHash = SHA-256(prevHash || payload)}; the single chain-head row is
 * pessimistically locked so concurrent writers serialize. Any retroactive edit of a hashed field
 * breaks the chain, which {@link #verifyChain()} detects.
 *
 * <p>Transaction rule (fail closed): {@link #record} must join the read-write transaction of the
 * business change. The audit entry and the change commit or roll back together, so a failed audit
 * write also fails the change.
 *
 * <p>Limit: the chain is tamper-evident, not tamper-resistant. A database writer can recompute the
 * whole chain and its head. SECURITY.md describes the external anchoring that closes this gap.
 */
@Service
@RequiredArgsConstructor
public class AuditService {

	/** Genesis hash seeded into AUDIT.CHAIN_HEAD by migration V5: SHA-256 of the string "genesis". */
	static final String GENESIS = sha256Hex("genesis");

	/** Payload format of rows written before V9: schema, table, action, rows and time only. */
	static final int PAYLOAD_V1 = 1;
	/** Payload format from V9: every field of {@link AuditEvent}, length-prefixed. */
	static final int PAYLOAD_V2 = 2;

	private final AuditLogRepository auditLogRepository;
	private final ChainHeadRepository chainHeadRepository;

	@Transactional(propagation = Propagation.MANDATORY)
	public AuditLog record(AuditEvent event) {
		if (TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
			throw new IllegalStateException("An audit entry must join a read-write transaction");
		}
		ChainHead head = chainHeadRepository.lockById(ChainHead.SINGLETON_ID)
				.orElseThrow(() -> new IllegalStateException("Audit chain head row is missing"));

		AuditLog entry = new AuditLog();
		entry.setEventTime(LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS));
		entry.setActor(event.actor());
		entry.setDbRole(event.dbRole());
		entry.setClientAddr(ClientAddress.current());
		entry.setRequestId(event.requestId() != null ? event.requestId() : TraceContextFilter.currentTraceId());
		entry.setLegalBasis(event.legalBasis());
		entry.setAction(event.action().name());
		entry.setSchemaName(event.schemaName());
		entry.setTableName(event.tableName());
		entry.setEntityId(event.entityId());
		entry.setOldRow(event.oldRow());
		entry.setNewRow(event.newRow());
		entry.setPayloadVersion(PAYLOAD_V2);
		entry.setPrevHash(head.getLastHash());
		entry.setRowHash(computeRowHash(head.getLastHash(), payload(entry)));
		AuditLog saved = auditLogRepository.save(entry);

		head.setLastHash(saved.getRowHash());
		chainHeadRepository.save(head);
		return saved;
	}

	/** Recompute the whole chain and report the first inconsistency, if any. */
	@Transactional(readOnly = true)
	public ChainVerificationResult verifyChain() {
		List<AuditLog> entries = auditLogRepository.findAllByOrderByAuditIdAsc();
		String expectedPrev = GENESIS;
		long checked = 0;
		for (AuditLog entry : entries) {
			checked++;
			String recomputed = computeRowHash(entry.getPrevHash(), payload(entry));
			if (!expectedPrev.equals(entry.getPrevHash()) || !recomputed.equals(entry.getRowHash())) {
				return new ChainVerificationResult(false, checked, entry.getAuditId());
			}
			expectedPrev = entry.getRowHash();
		}
		// Tail check: the chain head must point at the last entry's hash. Catches truncation or
		// deletion of the newest row(s) — the per-row loop alone cannot see a row that is gone.
		ChainHead head = chainHeadRepository.findById(ChainHead.SINGLETON_ID)
				.orElseThrow(() -> new IllegalStateException("Audit chain head row is missing"));
		if (!expectedPrev.equals(head.getLastHash())) {
			return new ChainVerificationResult(false, checked, null);
		}
		return new ChainVerificationResult(true, checked, null);
	}

	static String computeRowHash(String prevHash, String payload) {
		return sha256Hex(prevHash + payload);
	}

	static String payload(AuditLog entry) {
		Integer version = entry.getPayloadVersion();
		if (version == null || version == PAYLOAD_V1) {
			return payloadV1(entry);
		}
		if (version == PAYLOAD_V2) {
			return payloadV2(entry);
		}
		// An unknown version cannot be verified; the hash comparison then reports this row.
		return "unknown-payload-version:" + version;
	}

	private static String payloadV1(AuditLog entry) {
		return String.join("|",
				entry.getSchemaName(), entry.getTableName(), entry.getAction(),
				entry.getOldRow() == null ? "" : entry.getOldRow(),
				entry.getNewRow() == null ? "" : entry.getNewRow(),
				entry.getEventTime().toString());
	}

	/**
	 * Every field is written as {@code length:value}, and a null value as {@code -1:}. The encoding
	 * is unambiguous: a value that contains a separator cannot shift the fields after it.
	 */
	private static String payloadV2(AuditLog entry) {
		StringBuilder out = new StringBuilder("v2");
		for (String field : new String[] {
				entry.getEventTime().toString(), entry.getSchemaName(), entry.getTableName(),
				entry.getAction(), entry.getEntityId(), entry.getActor(), entry.getDbRole(),
				entry.getClientAddr(), entry.getRequestId(), entry.getLegalBasis(),
				entry.getOldRow(), entry.getNewRow() }) {
			if (field == null) {
				out.append("-1:");
			} else {
				out.append(field.length()).append(':').append(field);
			}
		}
		return out.toString();
	}

	private static String sha256Hex(String input) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			return HexFormat.of().formatHex(digest.digest(input.getBytes(StandardCharsets.UTF_8)));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 not available", e);
		}
	}
}
