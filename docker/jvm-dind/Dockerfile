FROM docker:27-dind

ENV GIT_SSH_COMMAND="ssh -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null"
ENV GRADLE_OPTS="-Dorg.gradle.vfs.watch=false"

ENV JAVA_HOME="/usr/lib/jvm/java-17-openjdk"
ENV PATH="$JAVA_HOME/bin:/opt/kotlin/bin:${PATH}"
ENV KOTLIN_VERSION="2.0.21"

RUN apk add --no-cache \
    bash curl zip unzip git openssh-client ca-certificates \
    openjdk17-jdk \
    maven gradle \
    socat

RUN mkdir -p /opt && \
    curl -fsSL -o /tmp/kotlin.zip \
      "https://github.com/JetBrains/kotlin/releases/download/v${KOTLIN_VERSION}/kotlin-compiler-${KOTLIN_VERSION}.zip" && \
    unzip -q /tmp/kotlin.zip -d /opt && \
    mv /opt/kotlinc /opt/kotlin && \
    rm -f /tmp/kotlin.zip

WORKDIR /root/agent-work
CMD ["sh"]