package ing.master.teamplanner.api;

import java.util.List;

import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

import ing.master.teamplanner.api.Dtos.ErrorBody;

public final class ApiExceptions {

    private ApiExceptions() {
    }

    public static class ValidationFailed extends RuntimeException {
        public final List<String> errors;

        public ValidationFailed(List<String> errors) {
            super("Validation failed");
            this.errors = errors;
        }
    }

    public static class Conflict extends RuntimeException {
        public Conflict(String message) {
            super(message);
        }
    }

    @Provider
    public static class ValidationFailedMapper implements ExceptionMapper<ValidationFailed> {
        @Override
        public Response toResponse(ValidationFailed e) {
            return Response.status(400).entity(new ErrorBody("Please fix these problems first.", e.errors)).build();
        }
    }

    @Provider
    public static class ConflictMapper implements ExceptionMapper<Conflict> {
        @Override
        public Response toResponse(Conflict e) {
            return Response.status(409).entity(new ErrorBody(e.getMessage(), List.of())).build();
        }
    }
}
