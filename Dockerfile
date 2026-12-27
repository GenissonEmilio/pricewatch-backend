FROM eclipse-temurin:21-jdk-jammy AS build
WORKDIR /app
# Sem unzip, o Maven Wrapper baixa o .tar.gz, que não confere com o SHA-256 fixado para o .zip.
RUN apt-get update && apt-get install --yes --no-install-recommends unzip
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY src/main src/main
RUN ./mvnw --batch-mode --no-transfer-progress -Dmaven.test.skip=true package

# A imagem JRE do Temurin não traz o módulo jdk.random, usado pelas novas tentativas do coletor.
FROM eclipse-temurin:21-jdk-jammy
WORKDIR /app
COPY --from=build /app/target/pricewatch-api-*.jar app.jar
# Limites para 512 MB. Não reduza o compilador com TieredStopAtLevel: o login passa de 1 s para 10 s com 0,1 CPU.
ENV HOST=0.0.0.0 \
    JAVA_TOOL_OPTIONS="-Xmx200m -Xss512k -XX:MaxMetaspaceSize=160m -XX:ReservedCodeCacheSize=64m -XX:+UseSerialGC"
USER nobody
CMD ["java", "-jar", "app.jar"]
