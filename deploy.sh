#!/bin/bash
set -e
echo "==> Building image..."
podman build -t watchshark:latest -f Containerfile .
echo "==> Starting container (compose)..."
podman-compose -f podman-compose.yml down 2>/dev/null || true
podman-compose -f podman-compose.yml up -d
echo "==> Waiting 5s for boot..."
sleep 5
podman logs --tail 20 watchshark || true
echo ""
echo "==> Local test: http://localhost:3001/health"
curl -s http://localhost:3001/health || echo "(not up yet, check logs)"
echo ""
echo "NEXT STEPS:"
echo "1. DNS is automatic: ~/containers/ddns/ddns-update.sh --force"
echo "2. Caddy site block already present in ~/containers/caddy/Caddyfile"
echo "4. Open https://watchshark.matko.dpdns.org"
