#!/usr/bin/env bash
set -e

PORT=${1:-8080}
PACKAGE="com.example.litertserver"
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

echo "================================================="
echo "   LiteRT Server - Personal Production Deploy    "
echo "================================================="

# 1. Build signed release APK
echo "📦 Building signed Release APK..."
cd "$PROJECT_DIR"
./gradlew assembleRelease

RELEASE_APK="$PROJECT_DIR/app/build/outputs/apk/release/app-release.apk"

if [ ! -f "$RELEASE_APK" ]; then
    echo "❌ Error: Release APK not found at $RELEASE_APK"
    exit 1
fi

echo "✅ Build complete: $RELEASE_APK"

# 2. Check ADB connection
DEVICE=$(adb devices | grep -w "device" | head -n 1 | awk '{print $1}')
if [ -z "$DEVICE" ]; then
    echo "⚠️ Warning: No ADB device connected. APK is ready at:"
    echo "   $RELEASE_APK"
    exit 0
fi

echo "📱 Connected Device: $DEVICE"

# 3. Install APK
echo "📲 Installing Release APK..."
adb -s "$DEVICE" install -r "$RELEASE_APK"

# 4. Configure permissions & Battery optimization for 24/7 background stability
echo "⚙️ Configuring background & storage permissions..."
adb -s "$DEVICE" shell "appops set $PACKAGE MANAGE_EXTERNAL_STORAGE allow" 2>/dev/null || true
adb -s "$DEVICE" shell "pm grant $PACKAGE android.permission.POST_NOTIFICATIONS" 2>/dev/null || true

echo "🔋 Whitelisting from battery optimizations (Doze mode exemption)..."
adb -s "$DEVICE" shell "dumpsys deviceidle whitelist +$PACKAGE" 2>/dev/null || true

# 5. Set up ADB Port Forwarding
echo "🔌 Setting up ADB port forwarding: localhost:$PORT -> device:$PORT..."
adb -s "$DEVICE" forward tcp:$PORT tcp:$PORT

# 6. Start server foreground service
echo "🚀 Starting LiteRT Server..."
adb -s "$DEVICE" shell "am start -n $PACKAGE/.MainActivity" >/dev/null 2>&1
sleep 1
adb -s "$DEVICE" shell "am start-foreground-service -n $PACKAGE/.InferenceService --es extra_model_path '/sdcard/Models/gemma-4-E4B-it.litertlm' --es extra_backend 'GPU' --ei extra_port $PORT" >/dev/null 2>&1

echo ""
echo "✨ Production Deployment Complete!"
echo "📡 Endpoints:"
echo "   - Local (via ADB): http://localhost:$PORT/health"
echo "   - OpenAI API:      http://localhost:$PORT/v1/chat/completions"
echo "   - Simple API:      http://localhost:$PORT/generate"
echo "================================================="
