FROM debian:bookworm-slim

RUN apt-get update && apt-get install -y \
    bash \
    ca-certificates \
    curl \
 && rm -rf /var/lib/apt/lists/*

# Claude Code native installer (self-contained binary, no Node.js needed).
RUN curl -fsSL https://claude.ai/install.sh | bash
ENV PATH="/root/.local/bin:${PATH}"

WORKDIR /root/agent-work
