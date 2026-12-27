package ua.obs.compliance.interfaces.grpc;

import com.google.protobuf.Any;
import com.google.rpc.ErrorInfo;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.protobuf.StatusProto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.CannotCreateTransactionException;
import ua.obs.compliance.domain.ComplianceProblem;

/** Status plus an ErrorInfo reason under domain obs.compliance.v1. */
public final class GrpcErrors {
    private static final Logger LOG = LoggerFactory.getLogger(GrpcErrors.class);

    private GrpcErrors() { }

    public static StatusRuntimeException failure(Status status, String reason, String message) {
        var details = ErrorInfo.newBuilder().setDomain("obs.compliance.v1").setReason(reason).build();
        return StatusProto.toStatusRuntimeException(com.google.rpc.Status.newBuilder()
                .setCode(status.getCode().value()).setMessage(message).addDetails(Any.pack(details)).build());
    }

    public static StatusRuntimeException translate(RuntimeException error) {
        return switch (error) {
            case StatusRuntimeException grpc -> grpc;
            case ComplianceProblem problem -> switch (problem.kind()) {
                case INVALID -> failure(Status.INVALID_ARGUMENT, problem.code(), "Invalid request");
                case NOT_FOUND -> failure(Status.NOT_FOUND, problem.code(), "Not available");
                case CONFLICT -> failure(Status.ABORTED, problem.code(), "Changed concurrently; reload before retrying");
                case REJECTED -> failure(Status.FAILED_PRECONDITION, problem.code(), "Precondition failed");
            };
            case DataAccessException store -> failure(Status.UNAVAILABLE, "STORE_UNAVAILABLE", "Compliance store unavailable");
            case CannotCreateTransactionException store -> failure(Status.UNAVAILABLE, "STORE_UNAVAILABLE", "Compliance store unavailable");
            default -> {
                LOG.error("Compliance operation failed: {}", error.getClass().getName());
                yield failure(Status.INTERNAL, "COMPLIANCE_OPERATION_FAILED", "Operation failed");
            }
        };
    }
}
