package cz.cvut.pmassistant.audit;

/**
 * Where the application records what it did. The port is write-only on purpose: code that makes changes can
 * add events but has no way to read or edit them.
 */
public interface AuditLog {

	/**
	 * Adds an event. It joins the caller's transaction, so a change and its audit event are stored together
	 * or not at all.
	 */
	void record(AuditEvent event);
}
