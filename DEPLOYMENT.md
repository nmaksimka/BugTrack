# Beget deployment

Build on a workstation or CI with Maven (Java 21), then copy the packaged JAR as app.jar to /opt/bugtrack together with compose.prod.yaml and Caddyfile. Store POSTGRES_PASSWORD, PUBLIC_HOST and PUBLIC_DOMAIN in a private .env. Keep the storage directory writable for UID 10001. Deploy with docker compose -f compose.prod.yaml up -d. PostgreSQL has no public port. Caddy requests public certificates for the IPv4 address and DuckDNS domain and handles renewal. The DNS A record must point to the VPS. The database and uploaded files persist independently of the containers.

The production profile disables demo data and SMTP, caps attachment sizes and uses local disk storage and database quota checks. Back up the DB and storage before upgrades. External error monitoring and automatic deployment can be added independently.
