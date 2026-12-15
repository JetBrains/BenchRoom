# The project image of the checkout tests, before the repository is in it: the tests clone the first commit into
# /project and commit the container, as an image with `repository_in_image` is made.
FROM alpine:3.20

RUN apk add --no-cache bash git openssh-client \
    && git config --system http.sslVerify false \
    && mkdir -p /root/.ssh && chmod 700 /root/.ssh \
    && printf 'Host *\n  StrictHostKeyChecking no\n  UserKnownHostsFile /dev/null\n  LogLevel ERROR\n' > /root/.ssh/config

WORKDIR /project
