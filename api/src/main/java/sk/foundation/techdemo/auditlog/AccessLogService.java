package sk.foundation.techdemo.auditlog;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import sk.foundation.techdemo.infrastructure.web.TraceContextFilter;

/**
 * Records read access to personal data (GDPR Art. 15 "who saw my data") into AUDIT.ACCESS_LOG,
 * with purpose, legal basis, accessed fields (CSV), and request correlation.
 *
 * <p>Transaction rule (fail closed): {@link #record} runs in its own read-write transaction, because
 * personal-data reads run in read-only transactions that must not write. The entry commits before
 * the caller returns data. When the entry cannot be written, the exception reaches the caller and
 * the read fails without data.
 */
@Service
@RequiredArgsConstructor
public class AccessLogService {

	private final AccessLogRepository accessLogRepository;

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void record(String actor, String personUid, String purpose, String legalBasis,
			String fields, String requestId) {
		AccessLog entry = new AccessLog();
		entry.setAccessedAt(LocalDateTime.now());
		entry.setActor(actor);
		entry.setPersonUid(personUid);
		entry.setPurpose(purpose);
		entry.setLegalBasis(legalBasis);
		entry.setFields(fields);
		entry.setRequestId(requestId != null ? requestId : TraceContextFilter.currentTraceId());
		accessLogRepository.save(entry);
	}

	@Transactional(readOnly = true)
	public List<AccessLog> forPerson(String personUid) {
		return accessLogRepository.findByPersonUidOrderByAccessedAtDesc(personUid);
	}
}
