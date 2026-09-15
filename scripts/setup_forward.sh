#!/usr/bin/env bash
set -e

PORT=${1:-8080}
PACKAGE="com.example.litertserver"

echo "=== LiteRT Server Setup ==="

# Get first connected adb device
DEVICE=$(adb devices | grep -w "device" | head -n 1 | awk '{print $1}')

if [ -z "$DEVICE" ]; then
    echo "❌ Error: No ADB devices found. Please connect your Pixel."
    exit 1
fi

echo "📱 Target Device: $DEVICE"

# Grant storage and notification permissions
echo "🔑 Granting storage and background permissions..."
adb -s "$DEVICE" shell "appops set $PACKAGE MANAGE_EXTERNAL_STORAGE allow" 2>/dev/null || true
adb -s "$DEVICE" shell "pm grant $PACKAGE android.permission.POST_NOTIFICATIONS" 2>/dev/null || true

# Set up port forward
echo "🔌 Forwarding TCP port $PORT -> $PORT..."
adb -s "$DEVICE" forward tcp:$PORT tcp:$PORT

# Launch app if not already running
echo "🚀 Launching LiteRT Server App..."
adb -s "$DEVICE" shell "am start -n $PACKAGE/.MainActivity" >/dev/null 2>&1

echo "⏳ Waiting for server on http://localhost:$PORT/health ..."
for i in {1..10}; do
    if curl -s "http://localhost:$PORT/health" >/dev/null 2>&1; then
        echo "✅ LiteRT Server is live!"
        curl -s "http://localhost:$PORT/health"
        echo ""
        exit 0
    fi
    sleep 1
done

echo "⚠️ Server has not finished starting yet. Check phone screen or app logs."
