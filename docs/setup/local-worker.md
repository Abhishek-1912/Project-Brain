# Running coding workers on this computer

Coding agents run in a locked-down Docker container. This guide is written for an 8 GB Apple silicon Mac.

## 1. Docker

Docker Desktop or Colima both work. Give the Docker VM about 3 GB of memory and 2 CPUs, which fits one worker at a time while the rest of the Mac stays usable. Colima uses less memory than Docker Desktop:

```bash
colima start --cpu 2 --memory 3
```

Keep at least 5 GB of free disk space. The worker image is about 1.5 GB, and each run downloads the client project's dependencies into its own throwaway volume.

## 2. Build the worker image

From the repository root:

```bash
docker build -t project-brain-worker:local worker
```

## 3. Create the worker network and its proxy

Workers have no direct internet. They reach only GitHub, Maven Central, the npm registry and the backend, through a small proxy.

```bash
docker network create --internal pb-worker-net
```

Run any small allowlist HTTP proxy (for example tinyproxy or Squid, configured to allow only `github.com`, `api.github.com`, `codeload.github.com`, `objects.githubusercontent.com`, `repo.maven.apache.org`, `registry.npmjs.org` and `host.docker.internal`) as a container named `pb-worker-proxy` on port 3128. Attach it to both the internal network and a normal one, so it can reach out while workers cannot:

```bash
docker network connect pb-worker-net pb-worker-proxy
```

Then set in `.env`:

```
WORKER_RUNNER=docker
WORKER_IMAGE=project-brain-worker:local
WORKER_NETWORK=pb-worker-net
WORKER_PROXY_URL=http://pb-worker-proxy:3128
WORKER_BACKEND_URL=http://host.docker.internal:8080
```

Without `pb-worker-net`, Project Brain refuses to start a coding run and says why.

## 4. If a worker gets stuck

Project Brain stops a worker that goes silent for two minutes or runs past twenty. To see or stop workers yourself:

```bash
docker ps --filter label=projectbrain.run
```

```bash
docker kill <container id>
```

Each container is removed when it stops. Old images and build cache can be cleared with:

```bash
docker builder prune -f
```
