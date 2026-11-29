# Disposable Local/Test IAM preview only; never a production artifact.
FROM node:24.13.0-bookworm-slim@sha256:4660b1ca8b28d6d1906fd644abe34b2ed81d15434d26d845ef0aced307cf4b6f AS web
WORKDIR /workspace
COPY packages/api-client packages/api-client
RUN npm ci --prefix packages/api-client && npm run build --prefix packages/api-client
COPY app/frontend/web app/frontend/web
RUN npm ci --prefix app/frontend/web && npm run build:customer --prefix app/frontend/web

FROM eclipse-temurin:21-jdk-jammy@sha256:b2711c65970c1227197c29c46e669bfdbb137524e9da0e664703a140ec25a040 AS java
WORKDIR /workspace/app/backend
COPY app/backend .
RUN chmod +x mvnw
RUN --mount=type=cache,target=/root/.m2 ./mvnw --batch-mode --no-transfer-progress -DskipTests test-compile dependency:copy-dependencies -DincludeScope=test -DoutputDirectory=target/iam-libs

FROM eclipse-temurin:21-jdk-jammy@sha256:b2711c65970c1227197c29c46e669bfdbb137524e9da0e664703a140ec25a040
WORKDIR /app
COPY --from=java /workspace/app/backend/target/classes /app/classes
COPY --from=java /workspace/app/backend/target/test-classes /app/test-classes
COPY --from=java /workspace/app/backend/target/iam-libs /app/lib
COPY --from=web /workspace/app/frontend/web/dist-customer /app/web
USER 1000:1000
ENTRYPOINT ["java","-cp","/app/classes:/app/test-classes:/app/lib/*","com.elogistic.backend.testsupport.DockerIamLocalRuntime"]
CMD ["serve"]
