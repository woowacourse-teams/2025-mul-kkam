FROM eclipse-temurin:21
WORKDIR /app
COPY app.jar app.jar
ENV TZ=Asia/Seoul
ENTRYPOINT ["java", "-Xmx460m", "-Xms256m", \
  "-Xlog:gc*:file=/logs/gc.log:time,uptime,level,tags", \
  "-XX:+HeapDumpOnOutOfMemoryError", "-XX:HeapDumpPath=/logs", \
  "-Duser.timezone=Asia/Seoul", "-Dspring.profiles.active=perf", \
  "-jar", "app.jar"]
