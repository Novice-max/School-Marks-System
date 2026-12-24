# Nightly encrypted backup of the Santa Ana database to Cloudflare R2.
# Runs as a Railway cron service; starts, backs up, exits.
FROM alpine:3.23

# postgresql18-client: pg_dump/psql 18 can dump any older server version
# aws-cli: talks to R2 (S3-compatible)   tzdata: Nairobi time in file names
RUN apk add --no-cache bash coreutils curl tzdata aws-cli postgresql18-client

# age v1.4.0 from the official release, matching the version that made the key
# (v1.4 keys are post-quantum "age1pq1..."; Alpine's packaged age is too old for them).
# The checksum is pinned so a tampered download fails the build.
ARG AGE_VERSION=v1.4.0
ARG AGE_SHA256=63d2f666efd5456eff86c956449ecb322f2b6eb6c5a5af4714ebb318650867cd
RUN curl -fsSLo /tmp/age.tgz "https://github.com/FiloSottile/age/releases/download/${AGE_VERSION}/age-${AGE_VERSION}-linux-amd64.tar.gz" \
 && echo "${AGE_SHA256}  /tmp/age.tgz" | sha256sum -c - \
 && tar -xzf /tmp/age.tgz -C /tmp \
 && install -m 0755 /tmp/age/age /usr/local/bin/age \
 && rm -rf /tmp/age /tmp/age.tgz \
 && age --version

COPY backup.sh /usr/local/bin/backup.sh
RUN chmod +x /usr/local/bin/backup.sh

CMD ["/usr/local/bin/backup.sh"]
