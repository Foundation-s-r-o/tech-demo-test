package sk.foundation.techdemo.auditlog;

import java.util.Objects;

/**
 * Canonical audit event: every field that the hash chain protects. {@code entityId} identifies the
 * changed row, so an audit entry is traceable without a payload. {@code clientAddr} stays null here;
 * {@link AuditService} takes it from the current HTTP request.
 */
public record AuditEvent(
		String schemaName,
		String tableName,
		AuditAction action,
		String entityId,
		String oldRow,
		String newRow,
		String actor,
		String dbRole,
		String requestId,
		String legalBasis) {

	public AuditEvent {
		Objects.requireNonNull(schemaName, "schemaName");
		Objects.requireNonNull(tableName, "tableName");
		Objects.requireNonNull(action, "action");
		Objects.requireNonNull(entityId, "entityId");
		Objects.requireNonNull(actor, "actor");
		Objects.requireNonNull(dbRole, "dbRole");
	}

	public static Builder of(String schemaName, String tableName, AuditAction action, String entityId) {
		return new Builder(schemaName, tableName, action, entityId);
	}

	/** Builder for the optional fields; the required ones come from {@link AuditEvent#of}. */
	public static final class Builder {
		private final String schemaName;
		private final String tableName;
		private final AuditAction action;
		private final String entityId;
		private String oldRow;
		private String newRow;
		private String actor;
		private String dbRole;
		private String requestId;
		private String legalBasis;

		private Builder(String schemaName, String tableName, AuditAction action, String entityId) {
			this.schemaName = schemaName;
			this.tableName = tableName;
			this.action = action;
			this.entityId = entityId;
		}

		public Builder oldRow(String value) {
			this.oldRow = value;
			return this;
		}

		public Builder newRow(String value) {
			this.newRow = value;
			return this;
		}

		public Builder actor(String username, String role) {
			this.actor = username;
			this.dbRole = role;
			return this;
		}

		public Builder requestId(String value) {
			this.requestId = value;
			return this;
		}

		public Builder legalBasis(String value) {
			this.legalBasis = value;
			return this;
		}

		public AuditEvent build() {
			return new AuditEvent(schemaName, tableName, action, entityId, oldRow, newRow, actor, dbRole,
					requestId, legalBasis);
		}
	}
}
