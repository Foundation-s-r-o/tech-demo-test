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

/** A previous password hash of a user, for the no-reuse rule of {@link PasswordPolicy}. */
@Getter
@Setter
@Entity
@Table(name = "PASSWORD_HISTORY")
public class PasswordHistory {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "HISTORY_ID", updatable = false)
	private Long historyId;

	@Column(name = "USER_ID", nullable = false, updatable = false)
	private Long userId;

	@Column(name = "PASSWORD_HASH", nullable = false, updatable = false)
	private String passwordHash;

	@Column(name = "CHANGED_AT", nullable = false, updatable = false)
	private LocalDateTime changedAt;
}
