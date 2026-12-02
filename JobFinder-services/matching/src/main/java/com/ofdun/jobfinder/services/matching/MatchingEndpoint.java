package com.ofdun.jobfinder.services.matching;

import com.ofdun.jobfinder.contracts.*;
import com.ofdun.jobfinder.services.runtime.RpcCalls;
import io.grpc.stub.StreamObserver;

final class MatchingEndpoint extends MatchingGrpc.MatchingImplBase {
    private final CandidateIndex index;

    MatchingEndpoint(CandidateIndex index) {
        this.index = index;
    }

    @Override
    public void findCandidates(MatchQuery request, StreamObserver<MatchResults> observer) {
        RpcCalls.respond(observer, () -> index.find(request));
    }
}
