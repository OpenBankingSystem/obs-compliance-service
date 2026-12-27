package ua.obs.compliance.interfaces.grpc;

import io.grpc.stub.StreamObserver;
import org.springframework.grpc.server.service.GrpcService;
import ua.obs.compliance.api.v1.*;
import ua.obs.compliance.application.CaseReview;
import ua.obs.compliance.domain.ComplianceProblem;
import ua.obs.compliance.domain.ReviewCase;

@GrpcService
public class ComplianceReviewGrpcService extends ComplianceReviewServiceGrpc.ComplianceReviewServiceImplBase {
    private final CaseReview review;
    public ComplianceReviewGrpcService(CaseReview review) { this.review = review; }

    @Override public void listCases(ListCasesRequest request, StreamObserver<ListCasesResponse> observer) {
        Calls.respond(observer, () -> {
            employee(request.getEmployeeId());
            var page = review.list(request.getState() == CaseState.CASE_STATE_UNSPECIFIED ? null : state(request.getState()),
                    request.hasClientId() ? ComplianceMessages.uuid(request.getClientId(), "INVALID_CLIENT_ID") : null,
                    request.getPageToken().isEmpty() ? null : ComplianceMessages.uuid(request.getPageToken(), "INVALID_PAGE_TOKEN"), request.hasPageSize() ? request.getPageSize() : 50);
            return ListCasesResponse.newBuilder().addAllCases(page.cases().stream().map(ComplianceMessages::reviewCase).toList())
                    .setNextPageToken(page.next() == null ? "" : page.next().toString()).build();
        });
    }
    @Override public void getCase(GetCaseRequest request, StreamObserver<Case> observer) {
        Calls.respond(observer, () -> {
            employee(request.getEmployeeId());
            return ComplianceMessages.reviewCase(review.get(id(request.getCaseId())));
        });
    }
    @Override public void decideCase(DecideCaseRequest request, StreamObserver<Case> observer) {
        Calls.respond(observer, () -> ComplianceMessages.reviewCase(review.decide(employee(request.getEmployeeId()), id(request.getCaseId()), request.getExpectedRevision(),
                state(request.getDecision()), request.getReason())));
    }
    @Override public void listLists(ListListsRequest request, StreamObserver<ListListsResponse> observer) {
        Calls.respond(observer, () -> {
            employee(request.getEmployeeId());
            return ListListsResponse.newBuilder().addAllLists(review.lists().stream().map(ComplianceMessages::list).toList()).build();
        });
    }

    private static java.util.UUID employee(String value) { return ComplianceMessages.uuid(value, "INVALID_EMPLOYEE_ID"); }
    private static java.util.UUID id(String value) { return ComplianceMessages.uuid(value, "INVALID_CASE_ID"); }
    private static ReviewCase.State state(CaseState value) {
        return switch (value) {
            case CASE_STATE_OPEN -> ReviewCase.State.OPEN;
            case CASE_STATE_CLEARED -> ReviewCase.State.CLEARED;
            case CASE_STATE_CONFIRMED -> ReviewCase.State.CONFIRMED;
            default -> throw ComplianceProblem.invalid("INVALID_CASE_STATE");
        };
    }
}
