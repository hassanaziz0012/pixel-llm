#!/usr/bin/env python3
"""
Test client for LiteRT-LM Local Server on Pixel 9.
Supports both direct HTTP requests and OpenAI Python SDK client.
"""

import json
import time
import requests

BASE_URL = "http://localhost:8080"


def test_health():
    print("--- 1. Testing /health endpoint ---")
    try:
        r = requests.get(f"{BASE_URL}/health", timeout=5)
        print(f"Status Code: {r.status_code}")
        print("Response:", json.dumps(r.json(), indent=2))
        return r.status_code == 200
    except Exception as e:
        print(f"Failed to connect: {e}")
        return False


def test_models():
    print("\n--- 2. Testing /v1/models endpoint ---")
    try:
        r = requests.get(f"{BASE_URL}/v1/models", timeout=5)
        print(f"Status Code: {r.status_code}")
        print("Available Models:", json.dumps(r.json(), indent=2))
    except Exception as e:
        print(f"Failed to get models: {e}")


def test_simple_generate(prompt: str):
    print(f"\n--- 3. Testing /generate with prompt: '{prompt}' ---")
    payload = {"prompt": prompt}
    start = time.time()
    try:
        r = requests.post(f"{BASE_URL}/generate", json=payload, timeout=60)
        elapsed = time.time() - start
        print(f"Status Code: {r.status_code} (took {elapsed:.2f}s)")
        data = r.json()
        print("Response:")
        print(data.get("response"))
        if "latencyMs" in data:
            print(f"Reported latency: {data['latencyMs']} ms")
    except Exception as e:
        print(f"Error during generate: {e}")


def test_openai_format(prompt: str):
    print(f"\n--- 4. Testing /v1/chat/completions (OpenAI Compatible) ---")
    payload = {
        "model": "gemma",
        "messages": [
            {"role": "system", "content": "You are a helpful and concise AI assistant running on a Pixel 9 device."},
            {"role": "user", "content": prompt}
        ],
        "temperature": 0.7
    }
    start = time.time()
    try:
        r = requests.post(f"{BASE_URL}/v1/chat/completions", json=payload, timeout=60)
        elapsed = time.time() - start
        print(f"Status Code: {r.status_code} (took {elapsed:.2f}s)")
        data = r.json()
        print("Response Content:")
        choices = data.get("choices", [])
        if choices:
            print(choices[0].get("message", {}).get("content"))
        print(f"Usage: {data.get('usage')}")
    except Exception as e:
        print(f"Error during chat completions: {e}")


if __name__ == "__main__":
    print(f"Connecting to LiteRT Server at {BASE_URL}...")
    if test_health():
        test_models()
        test_simple_generate("Explain the theory of relativity in 2 short bullet points.")
        test_openai_format("What is the capital of France and why is it famous?")
    else:
        print("\nEnsure ADB port forwarding is active: 'adb forward tcp:8080 tcp:8080'")
        print("And make sure the LiteRT Server app is started on the phone.")
