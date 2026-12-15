FROM debian:bookworm-slim

ENV GIT_SSH_COMMAND="ssh -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null"

RUN apt-get update && apt-get install -y \
    git \
    bash \
    coreutils \
 && rm -rf /var/lib/apt/lists/*

WORKDIR /root/agent-work