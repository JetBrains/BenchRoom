# A git server for the checkout tests: one repository, served over HTTPS with basic auth (lighttpd + git http-backend)
# and over SSH (key-only, git-shell). Its README is repo/v1/README.md at first; commit.sh adds later commits.
FROM alpine:3.20

RUN apk add --no-cache bash git git-daemon lighttpd lighttpd-mod_auth openssh-server openssl

# HTTPS: a self-signed certificate (the client image does not verify it) and the test login.
COPY lighttpd.conf /etc/lighttpd/git.conf
RUN openssl req -x509 -newkey rsa:2048 -nodes -days 3650 -subj "/CN=git-server" \
        -keyout /etc/lighttpd/server.pem -out /tmp/cert.pem 2>/dev/null \
    && cat /tmp/cert.pem >> /etc/lighttpd/server.pem && rm /tmp/cert.pem \
    && echo "benchroom:test-token-not-a-secret" > /etc/lighttpd/git-users \
    && chown lighttpd /etc/lighttpd/server.pem /etc/lighttpd/git-users

# SSH: host keys, a user `git` that may only run git, and a throwaway key pair made for this image. The tests copy the
# private key into the client container; nothing outside the test containers trusts it.
COPY sshd_config /etc/ssh/sshd_config
RUN ssh-keygen -A \
    && adduser -D -s /usr/bin/git-shell git \
    && sed -i 's/^git:!/git:*/' /etc/shadow \
    && mkdir -p /home/git/.ssh /srv/keys \
    && ssh-keygen -q -t ed25519 -N '' -C benchroom-test -f /srv/keys/client \
    && cp /srv/keys/client.pub /home/git/.ssh/authorized_keys \
    && chown -R git:git /home/git/.ssh && chmod 700 /home/git/.ssh && chmod 600 /home/git/.ssh/authorized_keys

# The repository, with the first commit. A commit is fetched by its hash, as BenchRoom does.
COPY repo /srv/repo-content
COPY commit.sh /usr/local/bin/commit.sh
RUN chmod +x /usr/local/bin/commit.sh \
    && git config --system user.name "BenchRoom test" && git config --system user.email "test@benchroom.invalid" \
    && git config --system init.defaultBranch main \
    && git config --system safe.directory '*' \
    && git init -q --bare /srv/git/project.git \
    && git -C /srv/git/project.git config uploadpack.allowAnySHA1InWant true \
    && git clone -q /srv/git/project.git /srv/work \
    && commit.sh /srv/repo-content/v1/README.md "First version" \
    && chown -R git:git /srv/git && chmod -R a+rX /srv/git

EXPOSE 22 8443
CMD ["sh", "-c", "/usr/sbin/sshd && lighttpd -f /etc/lighttpd/git.conf && tail -f /dev/null"]
