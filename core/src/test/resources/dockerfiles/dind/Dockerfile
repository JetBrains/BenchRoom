FROM docker:27-dind

RUN apk add --no-cache git bash

# A repository with one commit at fixed dates, so that its hash is known and cloning it needs no network.
RUN git init -q /root/sample-repo \
 && cd /root/sample-repo \
 && GIT_AUTHOR_DATE="2026-01-01T00:00:00Z" GIT_COMMITTER_DATE="2026-01-01T00:00:00Z" \
    git -c user.name=test -c user.email=test@example.com commit -q --allow-empty -m init

WORKDIR /root/agent-work
CMD ["sh"]
