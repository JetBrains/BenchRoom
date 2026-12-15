FROM docker:29-dind

# Install system tools and runtimes via apk (Alpine — no apt needed)
RUN apk add --no-cache \
        bash \
        curl \
        git \
        gettext \
        jq \
        make \
        nodejs \
        npm \
        python3 \
        py3-pip

# Point all docker CLI calls (including exec sessions) at the inner daemon socket.
# This avoids conflict with the host daemon when running with --network host.
#ENV DOCKER_HOST=unix:///var/run/inner-docker.sock

# The docker:dind base image exports DOCKER_VERSION=<engine-version>.
# The addons-server setup.py reads this and mistakenly uses it as the project
# image tag to pull. Clearing it forces the project to build the image locally.
ENV DOCKER_VERSION=""

WORKDIR /root/agent-work
CMD ["sleep", "infinity"]
