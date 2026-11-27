# LiteRT-LM Local HTTP Server for Pixel 9 & Gemma

An on-device Android server app running Google's **LiteRT-LM** engine with hardware acceleration (NPU/GPU), backed by an embedded **Ktor HTTP Server** (`http://0.0.0.0:8080`).

Designed to run automated scripts from a PC or local network using the **Gemma 4 E4B** (or E2B) quantized models installed in the Google AI Edge Gallery app without Android background throttling.

---

## Features

- 🚀 **Hardware Accelerated**: Leverages Google Pixel 9 EdgeTPU NPU and Mali GPU with automatic CPU fallback.
- 📱 **AI Edge Gallery Integration**: Auto-scans and loads `.litertlm` models directly from `/sdcard/Android/data/com.google.ai.edge.gallery/files/` or `/sdcard/Download/`.
- ⚡ **Background Foreground Service**: Runs with a CPU wake-lock and sticky foreground notification to prevent OS sleeping or task killing during automation scripts.
- 🌐 **Embedded Ktor HTTP Server**: Listens on port 8080 (0.0.0.0) with CORS enabled.
- 🤖 **OpenAI Compatible API**: Supports standard `POST /v1/chat/completions` and `GET /v1/models` in addition to simple `POST /generate`.
- 📊 **Modern Material 3 Dashboard**: Live log viewer, model selector, backend switcher, server toggle, and quick copy actions.

---

## Production Deployment (Personal Use)

To package and deploy a signed, permanent Release build with 24/7 background operation:

### 1-Click Production Deploy:
```bash
./scripts/deploy_production.sh
```

This script automatically:
1. Builds the signed Release APK (`app-release.apk`) using your local release keystore.
2. Installs the release APK to your connected Pixel device.
3. Grants all necessary storage and notification permissions.
4. Whitelists the app from Android Doze / battery optimizations so the HTTP server stays alive indefinitely.
5. Establishes ADB port forwarding (`localhost:8080` -> device `8080`) and starts the server.

### Manual Release Build:
```bash
# Build signed release APK
./gradlew assembleRelease

# Output located at:
# app/build/outputs/apk/release/app-release.apk
```

---

## API Endpoints

### 1. Simple Generate (`POST /generate`)
```bash
curl -X POST http://localhost:8080/generate \
  -H "Content-Type: application/json" \
  -d '{"prompt": "Give me a 3-bullet summary of quantum mechanics."}'
```

**Response:**
```json
{
  "response": "1. Quantum mechanics describes nature at the atomic scale.\n2. Particles exhibit wave-particle duality.\n3. Systems exist in superpositions until measured.",
  "latencyMs": 842,
  "tokensGenerated": 34
}
```

### 2. OpenAI Compatible Chat (`POST /v1/chat/completions`)
```bash
curl -X POST http://localhost:8080/v1/chat/completions \
  -H "Content-Type: application/json" \
  -d '{
    "model": "gemma-4-E4B-it",
    "messages": [
      {"role": "user", "content": "Explain gravity in one sentence."}
    ]
  }'
```

### 3. Server Health & Status (`GET /health`)
```bash
curl http://localhost:8080/health
```

### 4. List Discovered Models (`GET /v1/models`)
```bash
curl http://localhost:8080/v1/models
```

---

## Using with Python / OpenAI SDK

```python
from openai import OpenAI

client = OpenAI(
    base_url="http://localhost:8080/v1",
    api_key="litert" # Any dummy key
)

response = client.chat.completions.create(
    model="gemma",
    messages=[
        {"role": "system", "content": "You are a concise AI assistant."},
        {"role": "user", "content": "What is the speed of light?"}
    ]
)

print(response.choices[0].message.content)
```

---

## Interactive CLI Chat

Start a continuous multi-turn chat session with Gemma running on your Pixel:

```bash
# Start interactive chat (default localhost:8080)
python3 scripts/chat.py

# Or directly connect over Wi-Fi
python3 scripts/chat.py --url http://192.168.18.57:8080
```

Inside the chat:
- Type your message and press **Enter**.
- Use `/reset` to clear the conversation context.
- Use `/health` to check server status and memory.
- Use `/exit` or `Ctrl+C` to quit.

---

## Running Automated Client Tests

```bash
python3 scripts/test_client.py
```

## Author

Built by [Hassan Aziz](https://hassandev.me).
