FROM debian:bookworm-slim

RUN apt-get update && apt-get install -y \
    git \
    bash \
    coreutils \
    unzip  \
    maven \
 && rm -rf /var/lib/apt/lists/*

COPY calculator.zip /root/calculator.zip
RUN unzip /root/calculator.zip -d /root && rm /root/calculator.zip
RUN cd /root/calculator && mvn clean install

WORKDIR /root/agent-work