# The lookup service. CI runs `./gradlew :service:installDist` first and builds this from the
# repository root, so the image holds only the JRE and the installed distribution.
FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 app
COPY service/build/install/service /app
USER app
# Cloud Run sets PORT; 8080 when run anywhere else.
ENV PORT=8080
CMD ["/app/bin/service"]
