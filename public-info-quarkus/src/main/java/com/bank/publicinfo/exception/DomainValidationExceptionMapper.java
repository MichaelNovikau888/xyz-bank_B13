package com.bank.publicinfo.exception;

import com.bank.publicinfo.dto.ErrorResponseDto;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import org.jboss.logging.Logger;

@Provider
public class DomainValidationExceptionMapper implements ExceptionMapper<ValidationException> {
    private static final Logger LOG = Logger.getLogger(DomainValidationExceptionMapper.class);
    @Override
    public Response toResponse(ValidationException ex) {
        LOG.warnf("Validation failed: %s", ex.getMessage());
        return Response.status(Response.Status.BAD_REQUEST)
                .type(MediaType.APPLICATION_JSON)
                .entity(new ErrorResponseDto("VALIDATION_ERROR", ex.getMessage()))
                .build();
    }
}
