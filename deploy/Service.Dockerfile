FROM eclipse-temurin:25-jre-alpine
ARG SERVICE
COPY --chown=10001:10001 backend/${SERVICE}/target/${SERVICE}-*.jar /app.jar
ENV SERVER_ADDRESS=0.0.0.0
USER 10001
ENTRYPOINT ["java","-jar","/app.jar"]
