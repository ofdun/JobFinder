package com.ofdun.jobfinder.services.runtime;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import java.sql.SQLException;

public final class RpcCalls {
    @FunctionalInterface
    public interface Operation<T> {
        T run() throws Exception;
    }

    public static <T> void respond(StreamObserver<T> observer, Operation<T> operation) {
        try {
            observer.onNext(operation.run());
            observer.onCompleted();
        } catch (StatusRuntimeException e) {
            observer.onError(e);
        } catch (SQLException e) {
            String code = e.getSQLState();
            Status status =
                    code != null && code.startsWith("23")
                            ? Status.ALREADY_EXISTS
                            : Status.UNAVAILABLE;
            observer.onError(
                    status.withDescription(
                                    status == Status.ALREADY_EXISTS
                                            ? "Conflict or invalid reference"
                                            : "Database unavailable")
                            .asRuntimeException());
        } catch (IllegalArgumentException e) {
            observer.onError(
                    Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asRuntimeException());
        } catch (Exception e) {
            Telemetry.log(
                    "Dependency failure", java.util.Map.of("type", e.getClass().getSimpleName()));
            observer.onError(
                    Status.UNAVAILABLE
                            .withDescription("Dependency unavailable")
                            .asRuntimeException());
        }
    }

    public static void writable() {
        if (Environment.readOnly())
            throw Status.FAILED_PRECONDITION
                    .withDescription("Read-only instance; use writer")
                    .asRuntimeException();
    }
}
