"""أدوات مشتركة بين الوحدات + سجلّ الأوامر لقائمة المساعدة."""

# section -> list of (command, description)
COMMANDS: dict[str, list[tuple[str, str]]] = {}


def help_entry(section: str, command: str, desc: str):
    COMMANDS.setdefault(section, []).append((command, desc))


async def respond(event, text: str):
    """يعدّل رسالة الأمر إذا كانت منك، وإلا يرد عليها."""
    try:
        if event.out:
            await event.edit(text)
        else:
            await event.reply(text)
    except Exception:  # noqa: BLE001
        await event.respond(text)
