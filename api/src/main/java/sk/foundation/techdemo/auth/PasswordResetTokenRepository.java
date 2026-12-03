package sk.foundation.techdemo.auth;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, Long> {

	/** Locks the token row, so that two concurrent confirmations cannot both use one token. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	Optional<PasswordResetToken> findByTokenHash(String tokenHash);

	List<PasswordResetToken> findByUserIdAndUsedAtIsNull(Long userId);

	/**
	 * Marks the token as used only when it is still unused. The row count is 1 for the request
	 * that uses the token and 0 for every other request, whatever the database isolation level.
	 */
	@Modifying(flushAutomatically = true)
	@Query("update PasswordResetToken t set t.usedAt = :usedAt where t.tokenId = :id and t.usedAt is null")
	int markUsed(@Param("id") Long id, @Param("usedAt") LocalDateTime usedAt);
}
