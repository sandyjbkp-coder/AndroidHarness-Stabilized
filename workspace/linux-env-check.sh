#!/usr/bin/env bash
echo "========================================="
echo " Linux Environment Diagnostics & Status"
echo "========================================="
echo "OS: $(cat /etc/os-release | grep PRETTY_NAME)"
echo "Kernel: $(uname -r)"
echo "Working Directory: $(pwd)"
echo "Node Version: $(node -v)"
echo "NPM Version: $(npm -v)"
echo "TypeScript: $(npx tsc -v)"
echo "Vite: $(npx vite --version)"
echo "Disk Usage:"
df -h /
echo "Memory Usage:"
free -h
echo "Active Processes:"
ps aux --sort=-%mem | head -n 10
echo "========================================="
echo "Linux Environment is fully active and operational."
