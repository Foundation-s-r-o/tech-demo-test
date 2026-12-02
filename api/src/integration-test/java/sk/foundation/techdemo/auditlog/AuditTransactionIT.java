package sk.foundation.techdemo.auditlog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import sk.foundation.techdemo.BaseIT;

/**
 * Audit transaction semantics with real transaction boundaries. The class is deliberately not
 * {@code @Transactional}: an enclosing test transaction would hide the behaviour under test.
 * It uses its own in-memory database, because its rows commit.
 */
@TestPropertySource(properties =
		"spring.datasource.url=jdbc:h2:mem:audittransactionit;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE")
class AuditTransactionIT extends BaseIT {

	@Autowired
	private AuditService auditService;
	@Autowired
	private AccessLogService accessLogService;
	@Autowired
	private AuditLogRepository auditLogRepository;
	@Autowired
	private AccessLogRepository accessLogRepository;
	@Autowired
	private PlatformTransactionManager transactionManager;

	private TransactionTemplate readOnly;
	private TransactionTemplate readWrite;

	@BeforeEach
	void setUpTemplates() {
		readWrite = new TransactionTemplate(transactionManager);
		readOnly = new TransactionTemplate(transactionManager);
		readOnly.setReadOnly(true);
	}

	@Test
	void accessLogCommitsInItsOwnTransactionDuringAReadOnlyRead() {
		// given / when: a read-only read logs access and then rolls back
		readOnly.executeWithoutResult(status -> {
			accessLogService.record("admin", "P-TX-READ", "tx-test", null, "detail", "req-tx-read");
			status.setRollbackOnly();
		});

		// then: the access-log entry is committed independently of the read
		assertEquals(1, accessLogRepository.findByPersonUidOrderByAccessedAtDesc("P-TX-READ").size());
	}

	@Test
	void auditEntryRollsBackWithTheBusinessChange() {
		// given
		long before = auditLogRepository.count();

		// when: the business transaction writes an audit entry and then fails
		readWrite.executeWithoutResult(status -> {
			auditService.record(event("req-tx-rollback"));
			status.setRollbackOnly();
		});

		// then: no audit entry and no chain-head advance survive
		assertEquals(before, auditLogRepository.count());
		assertTrue(auditService.verifyChain().intact());
	}

	@Test
	void auditEntryCommitsWithTheBusinessChange() {
		// given
		long before = auditLogRepository.count();

		// when
		readWrite.executeWithoutResult(status -> auditService.record(event("req-tx-commit")));

		// then
		assertEquals(before + 1, auditLogRepository.count());
		assertTrue(auditService.verifyChain().intact());
	}

	@Test
	void auditOutsideATransactionIsRejected() {
		assertThrows(IllegalTransactionStateException.class, () -> auditService.record(event("req-tx-none")));
	}

	@Test
	void auditInsideAReadOnlyTransactionIsRejected() {
		assertThrows(IllegalStateException.class,
				() -> readOnly.executeWithoutResult(status -> auditService.record(event("req-tx-ro"))));
	}

	private static AuditEvent event(String requestId) {
		return AuditEvent.of("GDPR", "CONSENT", AuditAction.INSERT, "42")
				.actor("dpo", "DPO_OFFICER")
				.requestId(requestId)
				.build();
	}
}
