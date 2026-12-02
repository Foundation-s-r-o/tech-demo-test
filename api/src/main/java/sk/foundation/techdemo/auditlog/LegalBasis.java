package sk.foundation.techdemo.auditlog;

/**
 * Legal-basis codes (GDPR Art. 6 and Art. 9) for audit entries and read-access entries. A change or
 * read that carries its own basis (a religion row, a disclosure) records that value instead.
 */
public final class LegalBasis {

	/** Art. 6(1)(c): a legal obligation, here the civil registry act and the GDPR duties themselves. */
	public static final String LEGAL_OBLIGATION = "art6_1c";
	/** Art. 6(1)(e): a task in the public interest, here the minimal agency view. */
	public static final String PUBLIC_TASK = "art6_1e";
	/** Art. 15: the data subject reads or exports the own data. */
	public static final String DATA_SUBJECT_ACCESS = "art15";
	/** Art. 9(2)(g): special-category data (cause of death) processed under the registry act. */
	public static final String SPECIAL_CATEGORY_PUBLIC_INTEREST = "art9_2g_public_interest";

	private LegalBasis() {
	}
}
