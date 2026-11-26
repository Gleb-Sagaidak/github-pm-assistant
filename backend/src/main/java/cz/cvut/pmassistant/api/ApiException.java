package cz.cvut.pmassistant.api;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * A request that cannot be served, with the answer the client gets for it: a status and a problem detail
 * (RFC 9457), optionally with machine-readable properties such as the {@code reason} of a refusal. A service
 * throws it with the status that fits; {@link ApiExceptionHandler} writes it out.
 * <p>
 * The message is for logs and tests and may say more than the detail the client sees: a workspace of another user
 * is only "Not found", so its existence is never revealed.
 */
public class ApiException extends ErrorResponseException {

	private final String message;

	public ApiException(HttpStatus status, String detail) {
		this(status, detail, detail);
	}

	public ApiException(HttpStatus status, String detail, String message) {
		super(status, ProblemDetail.forStatusAndDetail(status, detail), null);
		this.message = message;
	}

	/** Something that does not exist for this user: a missing and a foreign one get the same answer, 404. */
	public static ApiException notFound(String message) {
		return new ApiException(HttpStatus.NOT_FOUND, "Not found", message);
	}

	/** Adds a machine-readable property to the answer, such as the reason of a refusal. */
	public ApiException with(String property, Object value) {
		getBody().setProperty(property, value);
		return this;
	}

	@Override
	public String getMessage() {
		return message;
	}
}
