# CI가 ./gradlew bootJar로 만든 파일을 담는다. Docker Hub는 익명 다운로드 횟수 제한이 있어 AWS가 제공하는 같은 이미지를 쓴다.
# AWS 쪽도 요청이 몰리면 거절하므로(429), 그때는 CI와 배포가 BASE를 Docker Hub의 공식 이미지로 바꿔 다시 만든다.
ARG BASE=public.ecr.aws/docker/library/eclipse-temurin:21-jre
FROM ${BASE}
RUN useradd --system --no-create-home app
WORKDIR /app
COPY build/libs/danyeoolgae-api-0.0.1.jar app.jar
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
