# Image of QALIPSIS compiled as GraalVM native executables, for the platform of the executables.
# They link the glibc 2.39 of the builder (GitHub runners ubuntu-24.04, GraalVM builder image), hence this base.
FROM ubuntu:24.04

LABEL org.opencontainers.image.licenses="AGPL-3.0-or-later OR LicenseRef-QALIPSIS-Commercial" \
      org.opencontainers.image.source="https://github.com/qalipsis/qalipsis-oss"

RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates curl tini fontconfig libfreetype6 fonts-dejavu-core \
    && rm -rf /var/lib/apt/lists/* \
    && mkdir -p /app/logs /app/config

WORKDIR /app

# The libraries are the ones of AWT, used to draw the charts and icons of the PDF reports.
COPY qalipsis qalipsis-head *.so /app/
RUN chmod -R 777 /app

EXPOSE 8400

ENTRYPOINT ["/usr/bin/tini", "--", "/app/qalipsis"]
