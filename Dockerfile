# Stage 1: Build frontend and PWA assets
FROM node:24-bookworm-slim AS frontend-builder

WORKDIR /build

COPY package.json package-lock.json ./

RUN npm ci

COPY scripts/ ./scripts/
COPY src/ ./src/

RUN npm run build:css


# Stage 2: Build Spring Boot application
FROM eclipse-temurin:21-jdk-jammy AS backend-builder

WORKDIR /build

COPY pom.xml mvnw ./
COPY .mvn/ ./.mvn/

COPY --from=frontend-builder /build/src/ ./src/

RUN sed -i 's/\r$//' mvnw \
    && chmod +x mvnw \
    && ./mvnw -B -ntp -DskipTests package


# Stage 3: Production runtime
FROM eclipse-temurin:21-jre-jammy AS runtime

WORKDIR /app

RUN groupadd --system app \
    && useradd --system --gid app \
       --home-dir /app \
       --shell /usr/sbin/nologin app

COPY --from=backend-builder --chown=app:app \
    /build/target/payment-tracker-0.0.1-SNAPSHOT.jar \
    /app/application.jar

USER app

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/application.jar"]