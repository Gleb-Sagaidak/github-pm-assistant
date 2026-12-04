package cz.cvut.pmassistant.audit.web;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.audit.AuditEventType;
import cz.cvut.pmassistant.audit.persistence.AuditEntry;
import cz.cvut.pmassistant.tenant.WorkspaceRef;

import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;

/**
 * Reading the audit log back, for the screen and for the evaluation. Reading is kept apart from writing on
 * purpose: code that records events cannot look at them, and this class has no way to change one. Every query is
 * limited to the workspace; an event of another workspace is never part of a page.
 */
@Service
public class AuditQueries {

	/** How many events a page holds. */
	public static final int PAGE_SIZE = 50;

	/** One event as the API shows it. */
	public record AuditView(long id, Instant occurredAt, String type, String actor, UUID runId, UUID suggestionId,
			Integer issueNumber, Map<String, Object> payload) {
	}

	/** A page of events, oldest first; {@code hasMore} tells whether a next page exists. */
	public record AuditPage(int page, boolean hasMore, List<AuditView> events) {
	}

	/** What to look for; a null field does not narrow the search. */
	public record Filter(UUID suggestionId, UUID runId, Integer issueNumber, String type, Instant from, Instant to) {
	}

	private final EntityManager entityManager;

	AuditQueries(EntityManager entityManager) {
		this.entityManager = entityManager;
	}

	/**
	 * @param page the number of the page, counting from zero
	 * @throws ApiException 400 if the type is not an event type
	 */
	@Transactional(readOnly = true)
	public AuditPage search(WorkspaceRef workspace, Filter filter, int page) {
		AuditEventType type = filter.type() == null ? null : parse(filter.type());
		CriteriaBuilder cb = entityManager.getCriteriaBuilder();
		CriteriaQuery<AuditEntry> query = cb.createQuery(AuditEntry.class);
		Root<AuditEntry> event = query.from(AuditEntry.class);

		List<Predicate> where = new ArrayList<>();
		where.add(cb.equal(event.get("workspaceId"), workspace.workspaceId()));
		if (filter.suggestionId() != null) {
			where.add(cb.equal(event.get("suggestionId"), filter.suggestionId()));
		}
		if (filter.runId() != null) {
			where.add(cb.equal(event.get("runId"), filter.runId()));
		}
		if (filter.issueNumber() != null) {
			where.add(cb.equal(event.get("issueNumber"), filter.issueNumber()));
		}
		if (type != null) {
			where.add(event.get("type").in(type.name(), formerName(type.name())));
		}
		if (filter.from() != null) {
			where.add(cb.greaterThanOrEqualTo(event.<Instant>get("occurredAt"), filter.from()));
		}
		if (filter.to() != null) {
			where.add(cb.lessThan(event.<Instant>get("occurredAt"), filter.to()));
		}
		query.select(event).where(where.toArray(Predicate[]::new)).orderBy(cb.asc(event.get("id")));

		int number = Math.max(page, 0);
		// One more than a page, to know whether there is a next one.
		List<AuditEntry> found = entityManager.createQuery(query).setFirstResult(number * PAGE_SIZE)
				.setMaxResults(PAGE_SIZE + 1).getResultList();
		boolean hasMore = found.size() > PAGE_SIZE;
		List<AuditView> events = found.stream().limit(PAGE_SIZE).map(AuditQueries::view).toList();
		return new AuditPage(number, hasMore, events);
	}

	private static AuditEventType parse(String type) {
		try {
			return AuditEventType.valueOf(type);
		}
		catch (IllegalArgumentException e) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "Unknown event type: " + type);
		}
	}

	private static AuditView view(AuditEntry entry) {
		return new AuditView(entry.getId(), entry.getOccurredAt(), currentName(entry.getType()), entry.getActor(),
				entry.getRunId(), entry.getSuggestionId(), entry.getIssueNumber(), entry.getPayload());
	}

	/*
	 * Suggestions used to be called proposals, and the log cannot be changed: events written before the rename keep
	 * their old type. Reading knows both names.
	 */
	private static final String PREFIX = "SUGGESTION_";
	private static final String FORMER_PREFIX = "PROPOSAL_";

	private static String formerName(String type) {
		return type.startsWith(PREFIX) ? FORMER_PREFIX + type.substring(PREFIX.length()) : type;
	}

	private static String currentName(String type) {
		return type.startsWith(FORMER_PREFIX) ? PREFIX + type.substring(FORMER_PREFIX.length()) : type;
	}
}
