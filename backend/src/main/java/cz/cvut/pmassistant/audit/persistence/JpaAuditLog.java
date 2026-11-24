package cz.cvut.pmassistant.audit.persistence;

import java.time.Clock;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import cz.cvut.pmassistant.audit.AuditEvent;
import cz.cvut.pmassistant.audit.AuditLog;

/** Stores audit events in the database, stamped with the time of the injected clock. */
@Component
public class JpaAuditLog implements AuditLog {

	private final AuditEntryRepository entries;
	private final Clock clock;

	JpaAuditLog(AuditEntryRepository entries, Clock clock) {
		this.entries = entries;
		this.clock = clock;
	}

	@Override
	@Transactional
	public void record(AuditEvent event) {
		entries.save(AuditEntry.of(event, clock.instant()));
	}
}
