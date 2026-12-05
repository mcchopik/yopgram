"""Inject repository secrets into the CI working tree without logging their values."""

import os
from pathlib import Path
import re


def configure(source: str, api_id: str, api_hash: str) -> str:
    if not re.fullmatch(r"[1-9][0-9]{0,9}", api_id) or int(api_id) > 2147483647:
        raise ValueError("TG_API_ID must be a positive Java integer")
    if not re.fullmatch(r"[0-9a-fA-F]{32}", api_hash):
        raise ValueError("TG_API_HASH must contain 32 hexadecimal characters")
    for pattern, replacement in (
        (r"public static int APP_ID = [^;]+;", f"public static int APP_ID = {api_id};"),
        (r'public static String APP_HASH = "[^"]*";',
         f'public static String APP_HASH = "{api_hash}";'),
    ):
        source, count = re.subn(pattern, lambda match: replacement, source)
        if count != 1:
            raise ValueError("Expected exactly one Telegram API declaration")
    return source


if __name__ == "__main__":
    path = Path("TMessagesProj/src/main/java/org/telegram/messenger/BuildVars.java")
    path.write_text(configure(path.read_text(), os.environ.get("TG_API_ID", ""),
                              os.environ.get("TG_API_HASH", "")))
    print("Telegram API configuration applied")
