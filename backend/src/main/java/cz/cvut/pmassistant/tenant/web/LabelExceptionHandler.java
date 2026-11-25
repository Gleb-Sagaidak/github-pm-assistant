package cz.cvut.pmassistant.tenant.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import cz.cvut.pmassistant.tenant.labels.LabelRolesInvalidException;
import cz.cvut.pmassistant.tenant.labels.LabelsNotConfirmedException;

/** Answers for label roles that cannot be applied, or are not confirmed yet. */
@RestControllerAdvice
class LabelExceptionHandler {

	@ExceptionHandler(LabelRolesInvalidException.class)
	ProblemDetail invalidRoles(LabelRolesInvalidException e) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
	}

	@ExceptionHandler(LabelsNotConfirmedException.class)
	ProblemDetail notConfirmed(LabelsNotConfirmedException e) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
	}
}
