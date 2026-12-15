FROM ubuntu:22.04

ARG DEBIAN_FRONTEND=noninteractive

ENV GIT_SSH_COMMAND="ssh -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null"

# Install dependencies
RUN apt-get update -y && \
    apt-get upgrade -y && \
    apt-get install -y software-properties-common curl zip unzip build-essential git && \
    apt-get clean && rm -rf /var/lib/apt/lists/*

# Install sdkman
RUN curl -s "https://get.sdkman.io" | bash

# Ensure sdkman is sourced in all shells
RUN echo 'source "/root/.sdkman/bin/sdkman-init.sh"' >> /root/.bashrc && \
    echo 'source "/root/.sdkman/bin/sdkman-init.sh"' >> /root/.profile

# Install JVM tools via sdkman
RUN bash -c "source /root/.sdkman/bin/sdkman-init.sh && \
    sdk install java 8.0.412-zulu && \
    sdk install java 11.0.23-tem && \
    sdk install java 17.0.11-tem && \
    sdk install java 21.0.3-tem && \
    sdk default java 17.0.11-tem && \
    sdk install maven && \
    sdk install gradle && \
    sdk install kotlin"

# Set JAVA_HOME, add all tools to PATH
ENV JAVA_HOME="/root/.sdkman/candidates/java/current"
ENV PATH="/root/.sdkman/candidates/java/current/bin:/root/.sdkman/candidates/maven/current/bin:/root/.sdkman/candidates/gradle/current/bin:/root/.sdkman/candidates/kotlin/current/bin:${PATH}"

# Install Android SDK commandline-tools and basic packages
ENV ANDROID_SDK_ROOT="/opt/android-sdk"
ENV PATH="$ANDROID_SDK_ROOT/cmdline-tools/latest/bin:$PATH"

RUN mkdir -p $ANDROID_SDK_ROOT/cmdline-tools && \
    cd $ANDROID_SDK_ROOT/cmdline-tools && \
    curl -o sdk.zip https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip && \
    unzip sdk.zip -d . && \
    mv cmdline-tools latest && \
    rm sdk.zip && \
    yes | $ANDROID_SDK_ROOT/cmdline-tools/latest/bin/sdkmanager --sdk_root=$ANDROID_SDK_ROOT "platform-tools" "platforms;android-34"

# Disable Gradle file system watching to prevent file watcher errors in Docker
ENV GRADLE_OPTS="-Dorg.gradle.vfs.watch=false"
RUN bash -c "source /root/.sdkman/bin/sdkman-init.sh && \
    sdk default java 11.0.23-tem"
# Create and set working directory
WORKDIR /root/agent-work
