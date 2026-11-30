FROM eclipse-temurin:21-jdk
WORKDIR /app
COPY . .
RUN javac -cp "lib/*" Main.java
CMD ["java", "-cp", ".:lib/*", "Main"]
