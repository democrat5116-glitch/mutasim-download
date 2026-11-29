"""
مساعد الذكاء الاصطناعي — يجرّب عدة مزوّدات مجانية بالترتيب.
إذا ما عندك أي مفتاح، يشتغل على Pollinations بدون مفتاح.
"""
import aiohttp
import config


def _providers():
    provs = []
    if config.GEMINI_KEY:
        provs.append(("https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
                      config.GEMINI_KEY, "gemini-2.0-flash"))
    if config.GROQ_KEY:
        provs.append(("https://api.groq.com/openai/v1/chat/completions",
                      config.GROQ_KEY, "llama-3.3-70b-versatile"))
    if config.OPENROUTER_KEY:
        provs.append(("https://openrouter.ai/api/v1/chat/completions",
                      config.OPENROUTER_KEY, "google/gemma-2-9b-it:free"))
    # الاحتياط المجاني بدون مفتاح
    provs.append(("https://text.pollinations.ai/openai", None, "openai"))
    return provs


async def ask(prompt: str, system: str = None, temperature: float = 0.7, max_tokens: int = 600) -> str:
    messages = []
    if system:
        messages.append({"role": "system", "content": system})
    messages.append({"role": "user", "content": prompt})

    last_err = None
    async with aiohttp.ClientSession() as http:
        for url, key, model in _providers():
            headers = {"Content-Type": "application/json", "User-Agent": "clean-userbot/1.0"}
            if key:
                headers["Authorization"] = f"Bearer {key}"
            if "openrouter" in url:
                headers["HTTP-Referer"] = "https://github.com/"
            body = {"model": model, "messages": messages, "temperature": temperature}
            try:
                async with http.post(url, json=body, headers=headers, timeout=aiohttp.ClientTimeout(total=90)) as r:
                    if r.status != 200:
                        last_err = f"{model}: HTTP {r.status}"
                        continue
                    data = await r.json(content_type=None)
                    content = data["choices"][0]["message"]["content"].strip()
                    if content:
                        return content
            except Exception as e:  # noqa: BLE001
                last_err = f"{model}: {e}"
                continue
    raise RuntimeError(last_err or "تعذّر الاتصال بأي مزوّد")
