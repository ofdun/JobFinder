# Build first: ./JobFinder/gradlew -p JobFinder bootJar
FROM gradle:9.1-jdk25
USER root
WORKDIR /app
COPY JobFinder/build/libs/*SNAPSHOT.jar /app/jobfinder.jar
COPY docker/backend/start.sh /app/start.sh
ENV JAVA_TOOL_OPTIONS="-Xms64m -Xmx320m -XX:MaxMetaspaceSize=192m -XX:ActiveProcessorCount=2"
ENTRYPOINT ["sh", "/app/start.sh"]
