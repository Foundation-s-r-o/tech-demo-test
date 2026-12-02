package sk.foundation.techdemo.auth;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import lombok.Getter;
import lombok.Setter;
import sk.foundation.techdemo.infrastructure.db.IdentifiableEntity;

/**
 * Application user for simple DB-backed login. TODO: keep this layer swappable until stronger
 * identity is implemented; see docs/UPGRADE_PLAN.md.
 */
@Getter
@Setter
@Entity
@Table(
		name = "USERS",
		uniqueConstraints = { @UniqueConstraint(name = User.UK_USERNAME, columnNames = "USERNAME") })
public class User extends IdentifiableEntity<Long> {

	private static final long serialVersionUID = 1L;

	public static final String UK_USERNAME = "UK_USERNAME";

	@Column(name = "USERNAME", nullable = false)
	private String username;

	@Column(name = "PASSWORD", nullable = false)
	private String password;

	@Column(name = "FIRST_NAME")
	private String firstName;

	@Column(name = "LAST_NAME")
	private String lastName;

	@Column(name = "ROLE", nullable = false)
	private String role;

	@Column(name = "ENABLED", nullable = false)
	private boolean enabled;

	/** Registry office scope for CLERK logins (NULL = central authority / non-clerk). */
	@Column(name = "OFFICE_CODE")
	private String officeCode;

	/** The person this login represents, for CITIZEN portal logins (NULL otherwise). */
	@Column(name = "PERSON_UID")
	private String personUid;

	/** Address for the self-service password reset link (NULL = no self-service reset). */
	@Column(name = "EMAIL")
	private String email;

	@Column(name = "PASSWORD_CHANGED_AT")
	private LocalDateTime passwordChangedAt;

}
