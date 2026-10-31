#!/usr/bin/env python3
"""
patch_eligibility.py - Патч Eligibility Check в antigravity-arm64

Находит и патчит проверку eligibility в бинаре Antigravity CLI (aarch64).
Принцип: функция validateEligibilityWithRetry получает ответ от сервера.
Если ответ содержит ineligible_tiers — блокирует сессию.
Патч заставляет функцию всегда идти по пути "eligible".

Использование:
  python3 patch_eligibility.py [--input antigravity-arm64] [--output antigravity-arm64-patched] [--verify]
"""

import sys
import struct
import shutil
import argparse
from pathlib import Path

# ─────────────────────────────────────────────────────────────────────────────
# Патч-таблица (file_offset, original_bytes, patched_bytes, description)
# ─────────────────────────────────────────────────────────────────────────────
PATCHES = [
    # Патч 1: пропустить ветку IneligibleTiers error
    # 0x8c59c30: cbnz x1, 0x8c59ee0  →  nop
    # Если сервер вернул ineligible_tiers (x1 != nil) — раньше прыгали на ошибку.
    # Теперь продолжаем выполнение как будто tiers пустые.
    (
        0x8c59c30,
        bytes.fromhex("811500b5"),  # cbnz x1, #0x1581 (→0x8c59ee0)
        bytes.fromhex("1f2003d5"),  # nop
        "NOP cbnz x1 [skip IneligibleTiers error branch]",
    ),

    # Патч 2: всегда идти на success path
    # 0x8c59c34: cbz x0, 0x8c59dc4  →  b 0x8c59dc4
    # Раньше: если x0==nil (нет результата), шли на success.
    # Теперь: всегда идём на success, не проверяя x0.
    # offset = (0x8c59dc4 - 0x8c59c34) / 4 = 0x190/4 = 100 = 0x64
    (
        0x8c59c34,
        bytes.fromhex("800c00b4"),  # cbz x0, #0xc80 (→0x8c59dc4)
        bytes.fromhex("64000014"),  # b #0x190 (→0x8c59dc4)
        "B→success: always branch to eligible path",
    ),
]


def verify_binary(data: bytes) -> bool:
    """Проверяет что бинарь — правильный ELF aarch64."""
    if data[:4] != b"\x7fELF":
        print("[!] Не ELF файл", file=sys.stderr)
        return False
    if data[4] != 2:  # EI_CLASS = ELFCLASS64
        print("[!] Не 64-bit ELF", file=sys.stderr)
        return False
    if data[18:20] != b"\xb7\x00":  # e_machine = EM_AARCH64 (183 = 0xb7)
        machine = struct.unpack_from("<H", data, 18)[0]
        print(f"[!] Не aarch64 (e_machine=0x{machine:x})", file=sys.stderr)
        return False
    return True


def check_patches(data: bytes) -> tuple[bool, list[str]]:
    """Проверяет что все патч-локации содержат ожидаемые оригинальные байты."""
    ok = True
    msgs = []
    for off, orig, patched, desc in PATCHES:
        actual = data[off : off + len(orig)]
        if actual == orig:
            msgs.append(f"  [OK]  0x{off:x}: {orig.hex()} ({desc})")
        elif actual == patched:
            msgs.append(f"  [~~]  0x{off:x}: уже пропатчен ({desc})")
        else:
            msgs.append(
                f"  [!!]  0x{off:x}: ожидали {orig.hex()}, нашли {actual.hex()} ({desc})"
            )
            ok = False
    return ok, msgs


def apply_patches(data: bytearray) -> int:
    """Применяет патчи. Возвращает число изменённых мест."""
    count = 0
    for off, orig, patched, desc in PATCHES:
        actual = data[off : off + len(orig)]
        if actual == bytearray(patched):
            print(f"  [~~] 0x{off:x}: уже пропатчен, пропускаем")
            continue
        if actual != bytearray(orig):
            print(
                f"  [!!] 0x{off:x}: неожиданные байты {actual.hex()}, пропускаем"
            )
            continue
        data[off : off + len(patched)] = patched
        print(f"  [OK] 0x{off:x}: {orig.hex()} → {patched.hex()} ({desc})")
        count += 1
    return count


def main():
    parser = argparse.ArgumentParser(description="Patch antigravity-arm64 eligibility check")
    parser.add_argument(
        "--input",
        default="bin/antigravity-arm64",
        help="Input binary (default: bin/antigravity-arm64)",
    )
    parser.add_argument(
        "--output",
        default=None,
        help="Output binary (default: input + '-patched')",
    )
    parser.add_argument(
        "--verify",
        action="store_true",
        help="Only verify patch locations, don't patch",
    )
    parser.add_argument(
        "--inplace",
        action="store_true",
        help="Patch input file in-place (creates .bak backup)",
    )
    args = parser.parse_args()

    src = Path(args.input)
    if not src.exists():
        print(f"[!] Файл не найден: {src}", file=sys.stderr)
        sys.exit(1)

    data = src.read_bytes()
    print(f"[*] Загружен: {src} ({len(data):,} bytes)")

    if not verify_binary(data):
        sys.exit(1)
    print("[*] ELF aarch64 — OK")

    print("\n[*] Проверка патч-локаций:")
    ok, msgs = check_patches(data)
    for m in msgs:
        print(m)

    if args.verify:
        sys.exit(0 if ok else 1)

    if not ok:
        print("\n[!] Не все локации совпадают — патч не применён")
        sys.exit(1)

    # Определяем выходной файл
    if args.inplace:
        bak = src.with_suffix(src.suffix + ".bak")
        shutil.copy2(src, bak)
        print(f"\n[*] Резервная копия: {bak}")
        dst = src
    else:
        dst = Path(args.output) if args.output else src.with_name(src.name + "-patched")

    data_mut = bytearray(data)
    print(f"\n[*] Применяю патчи → {dst}")
    n = apply_patches(data_mut)

    if n == 0:
        print("[!] Ни один патч не применён")
        sys.exit(1)

    dst.write_bytes(data_mut)
    dst.chmod(0o755)
    print(f"\n[+] Готово: {n} патч(а/ей) применено → {dst}")


if __name__ == "__main__":
    main()
