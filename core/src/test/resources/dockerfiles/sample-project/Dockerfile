FROM debian:bookworm-slim

RUN apt-get update && apt-get install -y git bash coreutils && rm -rf /var/lib/apt/lists/*
RUN git init /root/sample-project_clone
RUN git -C /root/sample-project_clone checkout -b main
RUN printf "Sample project\n" > /root/sample-project_clone/README.md
RUN git -C /root/sample-project_clone config user.name Example
RUN git -C /root/sample-project_clone config user.email example@example.com
RUN git -C /root/sample-project_clone add README.md
RUN GIT_AUTHOR_DATE="2020-01-01T00:00:00+00:00" GIT_COMMITTER_DATE="2020-01-01T00:00:00+00:00" git -C /root/sample-project_clone commit -m initial

WORKDIR /root/agent-work
