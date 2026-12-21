# Beget deployment

Build on a workstation or CI with Maven (Java 21), then copy the packaged JAR as app.jar to /opt/bugtrack together with compose.prod.yaml and Caddyfile. Store POSTGRES_PASSWORD and PUBLIC_HOST in a private .env. Keep the storage directory writable for UID 10001. Deploy with docker compose -f compose.prod.yaml up -d. PostgreSQL has no public port. Caddy requests a public short-lived IP certificate and handles renewal. The database and uploaded files persist independently of the containers.

The production profile disables demo data and SMTP, caps attachment sizes and uses local disk storage and database quota checks. Back up the DB and storage before upgrades. External error monitoring and automatic deployment can be added independently.
