FROM debian:13.3-slim

ARG DEBIAN_FRONTEND=noninteractive
ARG UV_VERSION=0.10.0

ENV GIT_SSH_COMMAND="ssh -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null"

# Install dependencies
RUN apt-get update -y && \
    apt-get upgrade -y && \
    apt-get install -y curl zip unzip build-essential git && \
    apt-get clean && rm -rf /var/lib/apt/lists/*

# Download the latest installer
ADD "https://astral.sh/uv/$UV_VERSION/install.sh" /uv-installer.sh

# Run the installer then remove it
RUN sh /uv-installer.sh && rm /uv-installer.sh

# Ensure the installed binary is on the `PATH`
ENV PATH="/root/.local/bin/:$PATH"

# Install Python versions via uv
RUN uv python install \
    3.8.20 \
    3.9.25 \
    3.10.19 \
    3.11.14 \
    3.12.12 \
    3.13.12 \
    3.14.3

# Set Python 3.14 as the default version, i.e., also create links from `python` and `python3` to `python3.14`, because
# uv by default only installs a `python3.x` binary in the path but no links to `python` and `python3`.
RUN uv python install --default --preview-features python-install-default

# Create and set working directory
WORKDIR /root/agent-work