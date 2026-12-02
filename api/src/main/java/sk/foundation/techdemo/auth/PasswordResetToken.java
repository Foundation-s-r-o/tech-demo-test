package sk.foundation.techdemo.auth;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.Getter;
import lombok.Setter;

/** A single-use password reset token. Only the SHA-256 hash of the raw token is stored. */
@Getter
@Setter
@Entity
@Table(name = "PASSWORD_RESET_TOKEN")
public class PasswordResetToken {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "TOKEN_ID", updatable = false)
	private Long tokenId;

	@Column(name = "USER_ID", nullable = false, updatable = false)
	private Long userId;

	@Column(name = "TOKEN_HASH", nullable = false, updatable = false)
	private String tokenHash;

	@Column(name = "CREATED_AT", nullable = false, updatable = false)
	private LocalDateTime createdAt;

	@Column(name = "EXPIRES_AT", nullable = false, updatable = false)
	private LocalDateTime expiresAt;

	@Column(name = "USED_AT")
	private LocalDateTime usedAt;
}
