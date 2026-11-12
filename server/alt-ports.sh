#!/usr/bin/env bash
# Lets WireGuard answer on UDP 443 and 53 as well as its own port, for networks that block it
# (hotels, offices, some public Wi-Fi). The VPN app tries 443, then 53 when the usual port is silent.
#
# Run once on the Oracle server:   sudo bash alt-ports.sh
# Then, in the Oracle Cloud console: Networking → Virtual cloud networks → your VCN → Security lists
# → Default → Add ingress rules: source 0.0.0.0/0, IP protocol UDP, destination port 443; and again for 53.
set -euo pipefail

[ "$(id -u)" = 0 ] || { echo "Run with sudo."; exit 1; }
IFACE=$(wg show interfaces | awk '{print $1}')
[ -n "$IFACE" ] || { echo "No WireGuard interface is up."; exit 1; }
PORT=$(wg show "$IFACE" listen-port)
NIC=$(ip route show default | awk '{print $5; exit}')
echo "WireGuard $IFACE listens on UDP $PORT; public interface $NIC."

for p in 443 53; do
  # Redirect incoming UDP $p on the public interface to WireGuard's port.
  iptables -t nat -C PREROUTING -i "$NIC" -p udp --dport "$p" -j REDIRECT --to-ports "$PORT" 2>/dev/null ||
    iptables -t nat -A PREROUTING -i "$NIC" -p udp --dport "$p" -j REDIRECT --to-ports "$PORT"
  # Oracle's Ubuntu image rejects unknown ports in INPUT; allow these before its REJECT rule.
  iptables -C INPUT -i "$NIC" -p udp --dport "$p" -j ACCEPT 2>/dev/null ||
    iptables -I INPUT 1 -i "$NIC" -p udp --dport "$p" -j ACCEPT
done
iptables -C INPUT -i "$NIC" -p udp --dport "$PORT" -j ACCEPT 2>/dev/null ||
  iptables -I INPUT 1 -i "$NIC" -p udp --dport "$PORT" -j ACCEPT

# Keep the rules after a reboot.
if command -v netfilter-persistent >/dev/null; then
  netfilter-persistent save
else
  DEBIAN_FRONTEND=noninteractive apt-get install -y iptables-persistent >/dev/null && netfilter-persistent save
fi
echo "Done. WireGuard now also answers on UDP 443 and 53 (after the Oracle security list rule)."
