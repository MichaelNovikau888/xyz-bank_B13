package com.bank.publicinfo.exception;

import com.bank.publicinfo.dto.ErrorResponseDto;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import org.jboss.logging.Logger;

@Provider
public class DuplicateResourceExceptionMapper implements ExceptionMapper<DuplicateResourceException> {
    private static final Logger LOG = Logger.getLogger(DuplicateResourceExceptionMapper.class);
    @Override
    public Response toResponse(DuplicateResourceException ex) {
        LOG.warnf("Duplicate resource: %s", ex.getMessage());
        return Response.status(Response.Status.CONFLICT)
                .type(MediaType.APPLICATION_JSON)
                .entity(new ErrorResponseDto("DUPLICATE_RESOURCE", ex.getMessage()))
                .build();
    }
}
