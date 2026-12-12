#!/bin/sh
# Renders the ACL file from environment passwords, then starts Redis (01-공통-인프라.md 5장).
# awk substitutes ${NAME} literally, so passwords are never evaluated as shell code.
set -eu
acl=/tmp/users.acl
umask 077
awk '{
  line = $0
  while (match(line, /\$\{[A-Z0-9_]+\}/)) {
    name = substr(line, RSTART + 2, RLENGTH - 3)
    if (!(name in ENVIRON) || ENVIRON[name] == "") { print "missing " name > "/dev/stderr"; exit 1 }
    line = substr(line, 1, RSTART - 1) ENVIRON[name] substr(line, RSTART + RLENGTH)
  }
  print line
}' /usr/local/etc/redis/users.acl.tmpl > "$acl"
exec redis-server --aclfile "$acl" --maxmemory 256mb --maxmemory-policy noeviction \
  --appendonly yes --appendfsync everysec --save "" --bind 0.0.0.0 --protected-mode no
