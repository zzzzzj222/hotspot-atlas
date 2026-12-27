FROM eclipse-temurin:21-jre
WORKDIR /opt/hotspots
RUN mkdir runtime && chown 10001:10001 runtime
COPY target/hotspots.jar app.jar
USER 10001:10001
ENV HOTSPOTS_BIND=0.0.0.0
EXPOSE 9095
ENTRYPOINT ["java", "-jar", "app.jar"]
