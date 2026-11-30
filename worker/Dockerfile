# The coding worker: Java 17, Maven, Node 20, git, ripgrep, Python 3.12 and Project Brain's coder.
# Built for both arm64 (Apple silicon) and amd64.
FROM node:20.18.1-bookworm-slim AS node

FROM eclipse-temurin:17.0.13_11-jdk-noble

RUN apt-get update \
 && apt-get install -y --no-install-recommends git ripgrep maven python3 python3-venv ca-certificates \
 && rm -rf /var/lib/apt/lists/*

COPY --from=node /usr/local/bin/node /usr/local/bin/node
COPY --from=node /usr/local/lib/node_modules /usr/local/lib/node_modules
RUN ln -s ../lib/node_modules/npm/bin/npm-cli.js /usr/local/bin/npm \
 && ln -s ../lib/node_modules/npm/bin/npx-cli.js /usr/local/bin/npx

COPY pyproject.toml /src/
COPY pb_worker /src/pb_worker
RUN python3 -m venv /opt/worker \
 && /opt/worker/bin/pip install --no-cache-dir /src \
 && rm -rf /src

# The container's file system is read-only apart from /work and /tmp, so every cache lives in /work.
ENV HOME=/work/home \
    MAVEN_OPTS="-Dmaven.repo.local=/work/m2" \
    npm_config_cache=/work/npm-cache \
    GRADLE_USER_HOME=/work/gradle \
    PYTHONDONTWRITEBYTECODE=1
RUN useradd --uid 10001 --home-dir /work/home --no-create-home worker \
 && mkdir -p /work && chown worker /work
USER 10001
WORKDIR /work

ENTRYPOINT ["/opt/worker/bin/python", "-m", "pb_worker.main"]
