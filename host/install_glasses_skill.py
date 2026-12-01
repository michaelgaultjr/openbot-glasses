#!/usr/bin/env python3
"""Install the shared presentation skill without replacing the user's refinements."""
from pathlib import Path


def install(source: Path, destination: Path) -> bool:
    content = source.read_bytes()
    destination.parent.mkdir(parents=True, exist_ok=True)
    try:
        # Exclusive creation also protects an existing file/symlink from replacement.
        with destination.open("xb") as output:
            output.write(content)
    except FileExistsError:
        return False
    return True


if __name__ == "__main__":
    source = Path(__file__).resolve().parent.parent / "skills/glasses/SKILL.md"
    destination = Path.home() / ".agents/skills/glasses/SKILL.md"
    created = install(source, destination)
    print(f"{'Installed' if created else 'Kept existing skill at'} {destination}")
    print("Edit this file to refine glasses responses for your OpenBot agents.")
