package cz.cvut.pmassistant.tenant.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import cz.cvut.pmassistant.tenant.labels.LabelRolesInvalidException;

/** Answers for label roles that cannot be applied. */
@RestControllerAdvice
class LabelExceptionHandler {

	@ExceptionHandler(LabelRolesInvalidException.class)
	ProblemDetail invalidRoles(LabelRolesInvalidException e) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
	}
}
