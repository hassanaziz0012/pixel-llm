#!/usr/bin/env python3
"""
Interactive CLI Chat Client for LiteRT-LM Local Server on Pixel 9.
Continuously prompts the user for input and renders assistant responses with multi-turn context.
"""

import argparse
import json
import os
import readline
import sys
import time
import requests

# ANSI Color Codes
CYAN = "\033[96m"
GREEN = "\033[92m"
YELLOW = "\033[93m"
RED = "\033[91m"
MAGENTA = "\033[95m"
BOLD = "\033[1m"
DIM = "\033[2m"
RESET = "\033[0m"


def check_server(base_url: str) -> dict:
    """Check if server is reachable and return health status."""
    try:
        r = requests.get(f"{base_url}/health", timeout=3)
        if r.status_code == 200:
            return r.json()
    except Exception:
        pass
    return {}


def print_banner(base_url: str, health: dict):
    print(f"\n{BOLD}{MAGENTA}======================================================{RESET}")
    print(f"{BOLD}{MAGENTA}       LiteRT-LM Gemma Chat - Pixel 9 Server          {RESET}")
    print(f"{BOLD}{MAGENTA}======================================================{RESET}")
    print(f"{DIM}Server URL: {base_url}{RESET}")
    if health:
        model = health.get("activeModel", "Unknown")
        backend = health.get("backend", "GPU")
        ready = health.get("isReady", False)
        status_color = GREEN if ready else YELLOW
        status_text = "Ready" if ready else "Loading"
        print(f"{DIM}Model: {model} | Backend: {backend} | Status: {status_color}{status_text}{RESET}")
    print(f"{DIM}Commands: /reset (clear context), /health (status), /exit (quit){RESET}")
    print(f"{MAGENTA}------------------------------------------------------{RESET}\n")


def send_chat_completion(base_url: str, messages: list) -> tuple[str, float, dict]:
    """Send conversation messages to /v1/chat/completions endpoint."""
    url = f"{base_url}/v1/chat/completions"
    payload = {
        "model": "gemma",
        "messages": messages,
        "temperature": 0.7
    }
    start = time.time()
    resp = requests.post(url, json=payload, timeout=120)
    elapsed = time.time() - start

    if resp.status_code != 200:
        raise RuntimeError(f"Server error ({resp.status_code}): {resp.text}")

    data = resp.json()
    choices = data.get("choices", [])
    if not choices:
        return "No response received.", elapsed, {}

    content = choices[0].get("message", {}).get("content", "").strip()
    usage = data.get("usage", {})
    return content, elapsed, usage


def trim_messages_to_budget(messages: list, max_estimated_tokens: int = 7000) -> list:
    """Trim oldest user/assistant turns if estimated token length exceeds budget, preserving system prompt."""
    if len(messages) <= 2:
        return messages

    def estimate_tokens(msgs):
        return sum(int(len(m.get("content", "").split()) * 1.35) + 6 for m in msgs)

    trimmed = list(messages)
    while len(trimmed) > 3 and estimate_tokens(trimmed) > max_estimated_tokens:
        trimmed.pop(1)  # remove oldest message after system prompt

    return trimmed


def reset_server_context(base_url: str):
    """Reset server conversation context."""
    try:
        requests.post(f"{base_url}/api/conversation/reset", timeout=5)
    except Exception:
        pass


def main():
    parser = argparse.ArgumentParser(description="Interactive LiteRT Gemma Chat Client")
    parser.add_argument(
        "--url",
        default=os.environ.get("LITERT_SERVER_URL", "http://localhost:8080"),
        help="Base URL of the LiteRT server (default: http://localhost:8080)"
    )
    parser.add_argument(
        "--system",
        default="You are a helpful, direct, and concise AI assistant running locally on a Google Pixel device.",
        help="System instruction for Gemma"
    )
    args = parser.parse_args()
    base_url = args.url.rstrip("/")

    # Check connection
    health = check_server(base_url)
    if not health:
        print(f"{RED}❌ Unable to connect to LiteRT Server at {base_url}{RESET}")
        print(f"{YELLOW}💡 Tips:{RESET}")
        print("  1. Make sure ADB port forwarding is enabled:")
        print(f"     {CYAN}adb forward tcp:8080 tcp:8080{RESET}")
        print("  2. Or start the server with:")
        print(f"     {CYAN}./scripts/deploy_production.sh{RESET}")
        print("  3. Or pass your phone's Wi-Fi IP directly:")
        print(f"     {CYAN}python3 scripts/chat.py --url http://192.168.18.57:8080{RESET}\n")
        sys.exit(1)

    print_banner(base_url, health)

    # Conversation history
    system_prompt = args.system
    messages = [{"role": "system", "content": system_prompt}]

    while True:
        try:
            # Prompt user
            user_input = input(f"{BOLD}{CYAN}You > {RESET}").strip()

            if not user_input:
                continue

            # Handle built-in commands
            if user_input.lower() in ("/exit", "/quit", "exit", "quit"):
                print(f"\n{DIM}Goodbye!{RESET}")
                break

            if user_input.lower() in ("/reset", "/clear"):
                messages = [{"role": "system", "content": system_prompt}]
                reset_server_context(base_url)
                print(f"{YELLOW}🧹 Conversation history cleared.{RESET}\n")
                continue

            if user_input.lower() == "/health":
                h = check_server(base_url)
                print(f"{YELLOW}Server Info:{RESET}\n{json.dumps(h, indent=2)}\n")
                continue

            # Append user message
            messages.append({"role": "user", "content": user_input})
            messages = trim_messages_to_budget(messages, max_estimated_tokens=7000)

            # Print thinking indicator
            print(f"{DIM}Thinking...{RESET}", end="\r", flush=True)

            # Request completion from server
            try:
                response_text, elapsed, usage = send_chat_completion(base_url, messages)
            except Exception as e:
                print(f"\r{RED}Error: {e}{RESET}\n")
                messages.pop()  # remove failed turn
                continue

            # Clear indicator line
            print(" " * 20, end="\r")

            # Print assistant response
            print(f"{BOLD}{GREEN}Gemma > {RESET}{response_text}")

            # Append assistant response to history
            messages.append({"role": "assistant", "content": response_text})

            # Print stats
            tokens = usage.get("completion_tokens", 0)
            speed = f" ({tokens / elapsed:.1f} tok/s)" if tokens > 0 and elapsed > 0 else ""
            print(f"{DIM}[{elapsed:.2f}s{speed}]{RESET}\n")

        except (KeyboardInterrupt, EOFError):
            print(f"\n{DIM}Exiting chat.{RESET}")
            break


if __name__ == "__main__":
    main()
