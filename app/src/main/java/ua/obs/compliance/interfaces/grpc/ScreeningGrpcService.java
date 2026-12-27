package ua.obs.compliance.interfaces.grpc;

import io.grpc.stub.StreamObserver;
import org.springframework.grpc.server.service.GrpcService;
import ua.obs.compliance.api.v1.*;
import ua.obs.compliance.application.Screening;
import ua.obs.compliance.domain.Subject;

@GrpcService
public class ScreeningGrpcService extends ScreeningServiceGrpc.ScreeningServiceImplBase {
    private final Screening screening;
    public ScreeningGrpcService(Screening screening) { this.screening = screening; }

    @Override public void screen(ScreenRequest request, StreamObserver<ScreenResponse> observer) {
        Calls.respond(observer, () -> {
            var answer = screening.screen(WorkloadAuthorizationInterceptor.CALLER.get(), new Subject(ComplianceMessages.uuid(request.getClientId(), "INVALID_CLIENT_ID"),
                    request.getSubjectType(), request.getSubjectId(), request.getPartiesList().stream().map(ComplianceMessages::party).toList()));
            return ScreenResponse.newBuilder().setStatus(ScreeningStatus.valueOf("SCREENING_STATUS_" + answer.status())).setScreeningId(answer.screeningId().toString()).build();
        });
    }
}
