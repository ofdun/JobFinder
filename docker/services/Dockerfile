FROM gradle:9.1-jdk25
USER root
ARG SERVICE
WORKDIR /app
COPY JobFinder-services/${SERVICE}/build/install/${SERVICE}/ /app/
ENV JAVA_TOOL_OPTIONS="-Xms24m -Xmx96m -XX:MaxMetaspaceSize=96m -XX:MaxDirectMemorySize=32m -XX:ActiveProcessorCount=2"
ENV SERVICE_EXECUTABLE=${SERVICE}
ENTRYPOINT ["sh", "-c", "exec /app/bin/$SERVICE_EXECUTABLE"]
