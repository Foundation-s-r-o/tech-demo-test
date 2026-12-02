package sk.foundation.techdemo.auditlog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@ExtendWith(MockitoExtension.class)
class AuditServiceTest {

	@Mock
	private AuditLogRepository auditLogRepository;

	@Mock
	private ChainHeadRepository chainHeadRepository;

	private static final String SCHEMA = "REGISTRY";
	private static final String TABLE = "PERSON";
	private static final String ENTITY_ID = "P-1";

	@InjectMocks
	private AuditService service;

	@AfterEach
	void clearReadOnlyFlag() {
		TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
	}

	@Test
	void genesisMatchesTheMigrationSeed() {
		// V5 seeds AUDIT.CHAIN_HEAD with sha256hex("genesis").
		assertEquals("aeebad4a796fcc2e15dc4c6061b45ed9b373f26adfc798ca7d2d8cc58182718e", AuditService.GENESIS);
	}

	@Test
	void rowHashIsDeterministicAndInputSensitive() {
		assertEquals(
				AuditService.computeRowHash("prev", "payload"),
				AuditService.computeRowHash("prev", "payload"));
		assertNotEquals(
				AuditService.computeRowHash("prev", "payload"),
				AuditService.computeRowHash("prev", "payload2"));
	}

	@Test
	void recordLinksToPreviousHashAndAdvancesHead() {
		// given
		ChainHead head = genesisHead();
		when(chainHeadRepository.lockById(ChainHead.SINGLETON_ID)).thenReturn(Optional.of(head));
		when(auditLogRepository.save(any(AuditLog.class))).thenAnswer(inv -> inv.getArgument(0));

		// when
		service.record(event());

		// then
		ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
		verify(auditLogRepository).save(captor.capture());
		AuditLog saved = captor.getValue();
		assertEquals(AuditService.GENESIS, saved.getPrevHash());
		assertEquals(AuditService.PAYLOAD_V2, saved.getPayloadVersion());
		assertEquals("P-1", saved.getEntityId());
		assertNotEquals(AuditService.GENESIS, saved.getRowHash());
		assertEquals(saved.getRowHash(), head.getLastHash(), "chain head advances to the new row hash");
		verify(chainHeadRepository).save(head);
	}

	@Test
	void recordRefusesAReadOnlyTransaction() {
		// given
		TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);

		// when / then
		assertThrows(IllegalStateException.class, () -> service.record(event()));
	}

	@Test
	void verifiesAChainOfVersionOneAndVersionTwoRows() {
		// given: a row written before V9 followed by a row in the full-event format
		AuditLog legacy = chained(AuditService.GENESIS, 1L, AuditService.PAYLOAD_V1, e -> { });
		AuditLog current = chained(legacy.getRowHash(), 2L, AuditService.PAYLOAD_V2, e -> { });
		givenChain(List.of(legacy, current), current.getRowHash());

		// when
		ChainVerificationResult result = service.verifyChain();

		// then
		assertTrue(result.intact());
		assertEquals(2, result.entriesChecked());
	}

	@Test
	void detectsTamperingWithEveryHashedMetadataField() {
		List<Consumer<AuditLog>> tamperings = List.of(
				e -> e.setActor("someone-else"),
				e -> e.setDbRole("SUPERVISOR"),
				e -> e.setRequestId("req-forged"),
				e -> e.setLegalBasis("art6_1e"),
				e -> e.setClientAddr("10.0.0.99"),
				e -> e.setEntityId("P-2"),
				e -> e.setNewRow("{\"uid\":\"y\"}"));
		for (Consumer<AuditLog> tamper : tamperings) {
			// given
			AuditLog entry = chained(AuditService.GENESIS, 7L, AuditService.PAYLOAD_V2, e -> { });
			givenChain(List.of(entry), entry.getRowHash());
			tamper.accept(entry);

			// when
			ChainVerificationResult result = service.verifyChain();

			// then
			assertFalse(result.intact());
			assertEquals(7L, result.firstBrokenId());
		}
	}

	@Test
	void separatorsInsideAValueCannotShiftFields() {
		// given: two entries whose naive "|"-joined payloads would be identical
		AuditLog first = chained(AuditService.GENESIS, 1L, AuditService.PAYLOAD_V2, e -> {
			e.setActor("a|b");
			e.setDbRole("c");
		});
		AuditLog second = chained(AuditService.GENESIS, 1L, AuditService.PAYLOAD_V2, e -> {
			e.setActor("a");
			e.setDbRole("b|c");
		});

		// when / then
		assertNotEquals(AuditService.payload(first), AuditService.payload(second));
	}

	private static AuditEvent event() {
		return AuditEvent.of(SCHEMA, TABLE, AuditAction.INSERT, ENTITY_ID)
				.newRow("{\"uid\":\"x\"}")
				.actor("admin", "SUPERVISOR")
				.requestId("req-1")
				.legalBasis("art6_1c")
				.build();
	}

	private static ChainHead genesisHead() {
		ChainHead head = new ChainHead();
		head.setId(ChainHead.SINGLETON_ID);
		head.setLastHash(AuditService.GENESIS);
		return head;
	}

	private void givenChain(List<AuditLog> entries, String headHash) {
		ChainHead head = genesisHead();
		head.setLastHash(headHash);
		when(auditLogRepository.findAllByOrderByAuditIdAsc()).thenReturn(entries);
		// A broken row ends the verification before the head check, so this stub can stay unused.
		lenient().when(chainHeadRepository.findById(ChainHead.SINGLETON_ID)).thenReturn(Optional.of(head));
	}

	private static AuditLog chained(String prevHash, Long id, int version, Consumer<AuditLog> customize) {
		AuditLog entry = new AuditLog();
		entry.setAuditId(id);
		entry.setEventTime(LocalDateTime.parse("2026-12-02T10:15:30"));
		entry.setActor("admin");
		entry.setDbRole("CLERK");
		entry.setClientAddr("127.0.0.1");
		entry.setRequestId("req-1");
		entry.setLegalBasis("art6_1c");
		entry.setAction(AuditAction.INSERT.name());
		entry.setSchemaName("REGISTRY");
		entry.setTableName("PERSON");
		entry.setEntityId("P-1");
		entry.setNewRow("{\"uid\":\"x\"}");
		entry.setPayloadVersion(version);
		customize.accept(entry);
		entry.setPrevHash(prevHash);
		entry.setRowHash(AuditService.computeRowHash(prevHash, AuditService.payload(entry)));
		return entry;
	}
}
