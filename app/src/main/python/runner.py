import traceback

def run_bot(script, text):
    """Runs the bot's on_message(text) defined in the user's script and returns the reply."""
    scope = {}
    try:
        exec(compile(script, "bot.py", "exec"), scope)
        handler = scope.get("on_message")
        if handler is None:
            return "تابع on_message در کد تعریف نشده است."
        reply = handler(text)
        return "" if reply is None else str(reply)
    except Exception:
        return "خطا در کد بات:\n" + traceback.format_exc(limit=2)
