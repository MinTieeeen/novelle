# SQL Server 2019 for Novelle (replaces the former AWS RDS instance, which was also 2019 Express).
# The official image has no Full-Text Search, which F2 search (CONTAINSTABLE) and schema/03_fulltext.sql
# need, so mssql-server-fts is added from Microsoft's Ubuntu 20.04 repository (the image's base).
FROM mcr.microsoft.com/mssql/server:2019-latest

USER root
RUN apt-get update \
 && apt-get install -y --no-install-recommends curl gnupg ca-certificates \
 && curl -fsSL https://packages.microsoft.com/keys/microsoft.asc | gpg --dearmor -o /usr/share/keyrings/microsoft-prod.gpg \
 && echo "deb [arch=amd64 signed-by=/usr/share/keyrings/microsoft-prod.gpg] https://packages.microsoft.com/ubuntu/20.04/mssql-server-2019 focal main" \
      > /etc/apt/sources.list.d/mssql-server-2019.list \
 && apt-get update \
 && apt-get install -y --no-install-recommends mssql-server-fts \
 && apt-get purge -y gnupg && apt-get autoremove -y \
 && rm -rf /var/lib/apt/lists/*

# sqlcmd lives in mssql-tools18 on recent images, mssql-tools on older ones; the healthcheck uses this link.
RUN ln -s "$(ls -d /opt/mssql-tools18/bin/sqlcmd /opt/mssql-tools/bin/sqlcmd 2>/dev/null | head -n1)" /usr/local/bin/sqlcmd

USER mssql
