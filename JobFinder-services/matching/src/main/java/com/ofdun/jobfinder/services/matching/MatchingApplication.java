package com.ofdun.jobfinder.services.matching;

import com.ofdun.jobfinder.services.runtime.*;

public final class MatchingApplication {
    public static void main(String[] args) throws Exception {
        Telemetry.initialize("matching");
        var database = new Database();
        var index = new CandidateIndex();
        if (!Environment.readOnly()) new IndexConsumer(database, index).start();
        Runtime.getRuntime().addShutdownHook(new Thread(database::close));
        ServiceHost.run("matching", new MatchingEndpoint(index), database::ready);
    }
}
