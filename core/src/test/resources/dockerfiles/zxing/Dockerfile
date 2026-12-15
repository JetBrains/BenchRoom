FROM debian:bookworm-slim

RUN apt-get update && apt-get install -y \
    git \
    bash \
    coreutils \
 && rm -rf /var/lib/apt/lists/*

WORKDIR /root/agent-work

RUN git clone https://github.com/zxing/zxing .