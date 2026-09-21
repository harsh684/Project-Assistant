FROM python:3.12-slim

WORKDIR /app

# Static-analysis binaries that are not on PyPI. Pinned: "latest" in an image
# build means the same Dockerfile produces different findings on different days,
# which makes a quality score impossible to compare against itself.
ARG GITLEAKS_VERSION=8.30.1
ARG OSV_SCANNER_VERSION=2.6.0

RUN set -eux; \
    apt-get update; \
    apt-get install -y --no-install-recommends curl ca-certificates git; \
    rm -rf /var/lib/apt/lists/*; \
    curl -fsSL -o /tmp/gitleaks.tar.gz \
        "https://github.com/gitleaks/gitleaks/releases/download/v${GITLEAKS_VERSION}/gitleaks_${GITLEAKS_VERSION}_linux_x64.tar.gz"; \
    tar -xzf /tmp/gitleaks.tar.gz -C /usr/local/bin gitleaks; \
    rm /tmp/gitleaks.tar.gz; \
    curl -fsSL -o /usr/local/bin/osv-scanner \
        "https://github.com/google/osv-scanner/releases/download/v${OSV_SCANNER_VERSION}/osv-scanner_linux_amd64"; \
    chmod +x /usr/local/bin/osv-scanner; \
    gitleaks version; \
    osv-scanner --version

# Dependencies first so the layer caches across source edits.
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY app.py .
COPY analysis.py .
COPY rules ./rules

# Non-root: this service parses and scans untrusted repository contents.
RUN useradd --create-home --uid 1000 toolbox
USER toolbox

# Semgrep writes caches and version-check state under $HOME; without a writable
# one it falls back to a read-only path and fails in a way that reads like a
# rule error rather than a permissions problem.
ENV HOME=/home/toolbox \
    SEMGREP_SEND_METRICS=off \
    SEMGREP_ENABLE_VERSION_CHECK=0

EXPOSE 8000
HEALTHCHECK --interval=10s --timeout=3s --retries=5 \
    CMD python -c "import urllib.request;urllib.request.urlopen('http://localhost:8000/health')"

CMD ["uvicorn", "app:app", "--host", "0.0.0.0", "--port", "8000"]
