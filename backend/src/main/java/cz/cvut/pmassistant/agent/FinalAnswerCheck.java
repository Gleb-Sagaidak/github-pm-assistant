package cz.cvut.pmassistant.agent;

import java.util.List;

import tools.jackson.databind.JsonNode;

/**
 * The domain check of a final answer, run after the schema has accepted it (the second line of NFR7). The schema
 * can say that a field is a string; only the agent knows that the string must be an existing label or a person
 * who can take the issue.
 * <p>
 * A check that finds problems is handled like a schema failure: the model is told what is wrong and may answer
 * once more, and an answer that is not acceptable twice fails the run. An exception that escapes is a bug and
 * fails the run as {@link FailureReason#INTERNAL_ERROR}.
 */
@FunctionalInterface
public interface FinalAnswerCheck {

	/**
	 * @return what is wrong with the answer, one readable sentence each, written for the model to act on; empty if
	 *         the answer is acceptable
	 */
	List<String> problems(JsonNode finalArguments, RunContext context);

	/** The check of an agent that has nothing to add to its schema. */
	static FinalAnswerCheck none() {
		return (finalArguments, context) -> List.of();
	}
}
