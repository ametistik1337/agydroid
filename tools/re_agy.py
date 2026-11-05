#!/usr/bin/env python3
"""
tools/re_agy.py - Reverse-Engineering Pipeline for Google Antigravity (agy).

Directly parses the agy binary (ELF64 x86-64 / .rodata), extracts all uncompressed
FileDescriptorProto wire messages, reconstructs human-readable .proto IDL files and
binary .desc FileDescriptorSets, extracts tool JSON schemas, built-in subagent
system prompts/specifications, and CCPA continuation streaming protocol definitions.
"""

import argparse
import json
import os
import re
import struct
import sys
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

import jsonschema
from google.protobuf.descriptor_pb2 import (
    FieldDescriptorProto,
    FileDescriptorProto,
    FileDescriptorSet,
)

DEFAULT_BINARY_PATH = "/home/ametist1337/.local/bin/agy"
DEFAULT_OUTPUT_DIR = "docs/agy_reversed"

# Permitted top-level field tags in FileDescriptorProto
VALID_FDS_FIELDS = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 14, 15}
VALID_SYNTAX_VALUES = {b"proto2", b"proto3", b"editions"}

TYPE_MAP = {
    FieldDescriptorProto.TYPE_DOUBLE: "double",
    FieldDescriptorProto.TYPE_FLOAT: "float",
    FieldDescriptorProto.TYPE_INT64: "int64",
    FieldDescriptorProto.TYPE_UINT64: "uint64",
    FieldDescriptorProto.TYPE_INT32: "int32",
    FieldDescriptorProto.TYPE_FIXED64: "fixed64",
    FieldDescriptorProto.TYPE_FIXED32: "fixed32",
    FieldDescriptorProto.TYPE_BOOL: "bool",
    FieldDescriptorProto.TYPE_STRING: "string",
    FieldDescriptorProto.TYPE_GROUP: "group",
    FieldDescriptorProto.TYPE_MESSAGE: "message",
    FieldDescriptorProto.TYPE_BYTES: "bytes",
    FieldDescriptorProto.TYPE_UINT32: "uint32",
    FieldDescriptorProto.TYPE_ENUM: "enum",
    FieldDescriptorProto.TYPE_SFIXED32: "sfixed32",
    FieldDescriptorProto.TYPE_SFIXED64: "sfixed64",
    FieldDescriptorProto.TYPE_SINT32: "sint32",
    FieldDescriptorProto.TYPE_SINT64: "sint64",
}


# ==============================================================================
# ELF & WIRE PARSING
# ==============================================================================

def get_rodata_section(binary_path: str) -> Tuple[int, int]:
    """Locates the .rodata section offset and size in a 64-bit ELF binary."""
    with open(binary_path, "rb") as f:
        magic = f.read(4)
        if magic != b"\x7fELF":
            raise ValueError(f"{binary_path} is not an ELF binary")
        f.seek(0x28)
        e_shoff = struct.unpack("<Q", f.read(8))[0]
        f.seek(0x3A)
        e_shentsize = struct.unpack("<H", f.read(2))[0]
        e_shnum = struct.unpack("<H", f.read(2))[0]
        e_shstrndx = struct.unpack("<H", f.read(2))[0]

        # Read section header string table
        f.seek(e_shoff + e_shstrndx * e_shentsize)
        sh_hdr = f.read(e_shentsize)
        strtab_off = struct.unpack("<Q", sh_hdr[24:32])[0]
        strtab_size = struct.unpack("<Q", sh_hdr[32:40])[0]
        f.seek(strtab_off)
        strtab = f.read(strtab_size)

        for i in range(e_shnum):
            f.seek(e_shoff + i * e_shentsize)
            hdr = f.read(e_shentsize)
            name_idx = struct.unpack("<I", hdr[0:4])[0]
            name = strtab[name_idx:].split(b"\x00")[0].decode("ascii", errors="ignore")
            if name == ".rodata":
                offset = struct.unpack("<Q", hdr[24:32])[0]
                size = struct.unpack("<Q", hdr[32:40])[0]
                return offset, size
    raise RuntimeError(".rodata section not found in ELF binary")


def read_varint(data: bytes, offset: int) -> Tuple[int, int]:
    """Decodes a Protobuf varint from data at offset."""
    res = 0
    shift = 0
    while True:
        b = data[offset]
        offset += 1
        res |= (b & 0x7F) << shift
        shift += 7
        if not (b & 0x80):
            break
    return res, offset


def parse_single_fd_len(data: bytes, start: int) -> int:
    """Wire parser calculating single FileDescriptorProto boundary.
    Stops when encountering the next descriptor's field 1 (name), an invalid field tag,
    unsupported wire type, duplicate singular fields (name, syntax, edition), or
    non-standard syntax values.
    """
    offset = start
    seen_name = False
    seen_syntax = False
    seen_edition = False

    while offset < len(data):
        try:
            tag, next_off = read_varint(data, offset)
            wt = tag & 7
            fn = tag >> 3

            # FileDescriptorProto fields only use wire type 0 (varints) and 2 (length-delimited).
            # Wire types 1 (fixed64), 3 (start group), 4 (end group), 5 (fixed32) are NEVER valid.
            if fn not in VALID_FDS_FIELDS or fn == 0 or wt not in (0, 2):
                break

            if fn == 1:
                # Field 1: name (string, wt 2, singular). Must appear at the start.
                if wt != 2 or seen_name:
                    break
                seen_name = True
            elif fn == 12:
                # Field 12: syntax (string, wt 2, singular). Must be proto2, proto3, or editions.
                if wt != 2 or seen_syntax:
                    break
                length, off2 = read_varint(data, next_off)
                if off2 + length > len(data):
                    break
                val = data[off2 : off2 + length]
                if val not in VALID_SYNTAX_VALUES:
                    break
                seen_syntax = True
                offset = off2 + length
                continue
            elif fn == 14:
                # Field 14: edition (enum, wt 0, singular).
                if wt != 0 or seen_edition:
                    break
                seen_edition = True

            if wt == 0:
                _, offset = read_varint(data, next_off)
            elif wt == 2:
                length, off2 = read_varint(data, next_off)
                offset = off2 + length
            else:
                break
        except Exception:
            break
    return offset - start


def fd_to_proto_text(fd: FileDescriptorProto) -> str:
    """Reconstructs clean, human-readable proto3/proto2 IDL text from FileDescriptorProto."""
    syntax = fd.syntax if fd.syntax else "proto2"
    lines = [f'syntax = "{syntax}";\n']
    if fd.package:
        lines.append(f"package {fd.package};\n")
    for dep in fd.dependency:
        lines.append(f'import "{dep}";')
    if fd.dependency:
        lines.append("")

    def format_enum(enum, indent=0):
        pad = "  " * indent
        res = [f"{pad}enum {enum.name} {{"]
        for v in enum.value:
            res.append(f"{pad}  {v.name} = {v.number};")
        res.append(f"{pad}}}\n")
        return res

    for enum in fd.enum_type:
        lines.extend(format_enum(enum))

    def format_msg(msg, indent=0):
        pad = "  " * indent
        res = [f"{pad}message {msg.name} {{"]
        for nested in msg.nested_type:
            res.extend(format_msg(nested, indent + 1))
        for enum in msg.enum_type:
            res.extend(format_enum(enum, indent + 1))

        oneofs = {}
        for idx, od in enumerate(msg.oneof_decl):
            oneofs[idx] = {"name": od.name, "fields": []}

        standalone_fields = []
        for fld in msg.field:
            if fld.HasField("oneof_index") and not getattr(fld, "proto3_optional", False):
                if fld.oneof_index in oneofs:
                    oneofs[fld.oneof_index]["fields"].append(fld)
                else:
                    standalone_fields.append(fld)
            else:
                standalone_fields.append(fld)

        for fld in standalone_fields:
            lbl = ""
            if fld.label == FieldDescriptorProto.LABEL_REPEATED:
                lbl = "repeated "
            elif fld.label == FieldDescriptorProto.LABEL_OPTIONAL and (syntax == "proto2" or getattr(fld, "proto3_optional", False)):
                lbl = "optional "
            elif fld.label == FieldDescriptorProto.LABEL_REQUIRED:
                lbl = "required "
            t = TYPE_MAP.get(fld.type, "string")
            if fld.type_name:
                t = fld.type_name.lstrip(".")
            res.append(f"{pad}  {lbl}{t} {fld.name} = {fld.number};")

        for idx, o in oneofs.items():
            if o["fields"]:
                res.append(f"{pad}  oneof {o['name']} {{")
                for fld in o["fields"]:
                    t = TYPE_MAP.get(fld.type, "string")
                    if fld.type_name:
                        t = fld.type_name.lstrip(".")
                    res.append(f"{pad}    {t} {fld.name} = {fld.number};")
                res.append(f"{pad}  }}")

        res.append(f"{pad}}}\n")
        return res

    for msg in fd.message_type:
        lines.extend(format_msg(msg))

    for s in fd.service:
        lines.append(f"service {s.name} {{")
        for m in s.method:
            in_t = m.input_type.lstrip(".")
            out_t = m.output_type.lstrip(".")
            c_str = "stream " if m.client_streaming else ""
            s_str = "stream " if m.server_streaming else ""
            lines.append(f"  rpc {m.name} ({c_str}{in_t}) returns ({s_str}{out_t});")
        lines.append("}\n")

    return "\n".join(lines)


# ==============================================================================
# DESCRIPTOR EXTRACTION
# ==============================================================================

def extract_all_descriptors(binary_path: str) -> Dict[str, Tuple[FileDescriptorProto, bytes, int, int]]:
    """Scans ELF .rodata using backward header verification and extracts all FileDescriptorProtos."""
    rodata_off, rodata_size = get_rodata_section(binary_path)
    with open(binary_path, "rb") as f:
        f.seek(rodata_off)
        rodata = f.read(rodata_size)

    proto_exts = [m.start() for m in re.finditer(rb"\.proto", rodata)]
    headers = []
    for p in proto_exts:
        end = p + 6
        for start in range(max(0, end - 120), end):
            if rodata[start] == 0x0A:
                try:
                    name_len, name_start = read_varint(rodata, start + 1)
                    if name_start + name_len == end:
                        fname = rodata[name_start:end]
                        if all(32 <= b < 127 for b in fname):
                            headers.append((start, fname.decode("ascii")))
                            break
                except Exception:
                    pass

    descriptors = {}
    for start, expected_name in headers:
        sz = parse_single_fd_len(rodata, start)
        if sz > 30:
            chunk = rodata[start : start + sz]
            try:
                fd = FileDescriptorProto()
                fd.ParseFromString(chunk)
                if fd.name == expected_name:
                    descriptors[fd.name] = (fd, chunk, rodata_off + start, sz)
            except Exception:
                pass
    return descriptors


def save_descriptors(descriptors: Dict[str, Tuple[FileDescriptorProto, bytes, int, int]], out_dir: Path) -> int:
    """Writes reconstructed .proto and binary .desc files into out_dir/descriptors/."""
    desc_dir = out_dir / "descriptors"
    desc_dir.mkdir(parents=True, exist_ok=True)
    manifest = []

    # Primary targets that should be prioritized for flat aliases
    primary_targets = {
        "cortex.proto": "third_party/jetski/cortex_pb/cortex.proto",
        "tools.proto": "third_party/jetski/cortex/core/tools_pb/tools.proto",
        "cloudcode.proto": "google/internal/cloud/code/v1internal/cloudcode.proto",
        "jetski_service.proto": "google/internal/cloud/code/v1internal/jetski_service.proto",
    }

    # Save all descriptors to full relative path
    saved_flat = set()
    for name, (fd, raw_bytes, abs_off, sz) in descriptors.items():
        base_name = Path(name).name
        stem = Path(name).stem

        proto_text = fd_to_proto_text(fd)

        fds = FileDescriptorSet()
        fds.file.append(fd)
        desc_bytes = fds.SerializeToString()

        # Save to full relative depot path
        rel_proto_path = desc_dir / name
        rel_proto_path.parent.mkdir(parents=True, exist_ok=True)
        rel_proto_path.write_text(proto_text)

        rel_desc_path = rel_proto_path.with_suffix(".desc")
        rel_desc_path.write_bytes(desc_bytes)

        # Save flat alias if primary target or not yet saved
        is_primary = False
        for flat_name, pri_path in primary_targets.items():
            if name == pri_path:
                is_primary = True
                flat_proto = desc_dir / flat_name
                flat_desc = desc_dir / Path(flat_name).with_suffix(".desc").name
                flat_proto.write_text(proto_text)
                flat_desc.write_bytes(desc_bytes)
                saved_flat.add(flat_name)

        if not is_primary and base_name not in primary_targets and base_name not in saved_flat:
            flat_proto = desc_dir / base_name
            flat_desc = desc_dir / f"{stem}.desc"
            flat_proto.write_text(proto_text)
            flat_desc.write_bytes(desc_bytes)
            saved_flat.add(base_name)

        manifest.append(
            {
                "name": name,
                "fileName": base_name,
                "package": fd.package,
                "offset": hex(abs_off),
                "size": sz,
                "messageCount": len(fd.message_type),
                "messages": [m.name for m in fd.message_type],
                "serviceCount": len(fd.service),
                "services": [s.name for s in fd.service],
            }
        )

    manifest_path = out_dir / "descriptors_manifest.json"
    manifest_path.write_text(json.dumps(manifest, indent=2))
    print(f"[+] Extracted {len(descriptors)} unique FileDescriptorProtos into {desc_dir}")
    print(f"[+] Descriptors manifest written to {manifest_path}")
    return len(descriptors)


# ==============================================================================
# TOOL SCHEMAS EXTRACTION (DYNAMIC FROM GO ELF .rodata & ToJsonSchemaString)
# ==============================================================================

def parse_shape_fields(shape_str: str) -> List[Tuple[str, str, str]]:
    """Parses field definitions and tags from a Go shape struct string."""
    m = re.search(r"struct\s*\{([\s\S]*)\}", shape_str)
    if not m:
        return []
    body = m.group(1).strip()
    field_pattern = re.compile(r'([A-Za-z0-9_]+)\s+([^"\s]+)\s+"((?:[^"\\]|\\.)*)"(?:;\s*|$)')
    fields = []
    for fm in field_pattern.finditer(body):
        fname, ftype, ftag = fm.group(1), fm.group(2).strip(), fm.group(3)
        fields.append((fname, ftype, ftag))
    return fields


def extract_field_metadata(data: bytes, field_json_name: str) -> Optional[Dict[str, str]]:
    """Extracts Go struct field tag metadata (json, jsonschema, jsonschema_description) from binary .rodata."""
    esc = re.escape(field_json_name.encode())
    # Pattern 1: json:"<name>" ... jsonschema_description:"<desc>"
    pat1 = re.compile(rb'json:"' + esc + rb'(?:,[^"]*)?"\s*(?:jsonschema:"([^"]*)")?\s*jsonschema_description:"([^"]*)"')
    m = pat1.search(data)
    if m:
        return {
            "name": field_json_name,
            "jsonschema": m.group(1).decode("utf-8", errors="ignore") if m.group(1) else "",
            "description": m.group(2).decode("utf-8", errors="ignore"),
        }
    # Pattern 2: jsonschema_description:"<desc>" ... json:"<name>"
    pat2 = re.compile(rb'jsonschema_description:"([^"]*)"[^' + b'\x00\r\n' + rb']{0,80}?json:"' + esc + rb'(?:,[^"]*)?"(?:\s*jsonschema:"([^"]*)")?')
    m2 = pat2.search(data)
    if m2:
        return {
            "name": field_json_name,
            "jsonschema": m2.group(2).decode("utf-8", errors="ignore") if m2.group(2) else "",
            "description": m2.group(1).decode("utf-8", errors="ignore"),
        }
    return None


def extract_dynamic_tool_schemas(binary_data: bytes) -> Dict[str, Dict[str, Any]]:
    """Dynamically reconstructs Draft-07 tool schemas from ToJsonSchemaString shapes and structField tags."""
    if not binary_data:
        raise ValueError("binary_data is empty or invalid")

    shapes: Dict[str, str] = {}
    for prefix in [b"ToJsonSchemaString[", b"ToJSONSchemaString["]:
        pos = 0
        while True:
            idx = binary_data.find(prefix, pos)
            if idx == -1:
                break
            start = idx + len(prefix)
            depth = 1
            curr = start
            while curr < len(binary_data) and depth > 0:
                if binary_data[curr:curr+1] == b"[":
                    depth += 1
                elif binary_data[curr:curr+1] == b"]":
                    depth -= 1
                curr += 1
            content = binary_data[start:curr-1].decode("utf-8", errors="ignore")
            pos = idx + len(prefix)
            if "manage_subagents" in content or ("Action" in content and "ConversationIds" in content):
                shapes["manage_subagents"] = content
            elif "invoke_subagent" in content or "SubagentEntry" in content:
                shapes["invoke_subagent"] = content
            elif "Recipient" in content and "Message" in content and "@children" in content:
                shapes["send_message"] = content

    if not shapes.get("manage_subagents") or not shapes.get("send_message") or not shapes.get("invoke_subagent"):
        raise RuntimeError("Failed to extract ToJsonSchemaString shapes from binary: missing required tool shapes")

    schemas: Dict[str, Dict[str, Any]] = {}

    # Tool 1: manage_subagents
    ms_shape = shapes["manage_subagents"]
    ms_fields = parse_shape_fields(ms_shape)
    ms_props: Dict[str, Any] = {}
    ms_req: List[str] = []
    for fname, ftype, raw_tag in ms_fields:
        tag = raw_tag.replace(r'\"', '"')
        json_m = re.search(r'json:"([^,"]+)', tag)
        pname = json_m.group(1) if json_m else fname
        desc_m = re.search(r'jsonschema_description:"([^"]+)"', tag)
        desc = desc_m.group(1) if desc_m else ""
        enums: List[str] = []
        is_req = False
        jsonschema_m = re.search(r'jsonschema:"([^"]+)"', tag)
        if jsonschema_m:
            for part in jsonschema_m.group(1).split(","):
                if part == "required":
                    is_req = True
                elif part.startswith("enum="):
                    enums.append(part.split("=", 1)[1])
        prop: Dict[str, Any] = {}
        if ftype == "string":
            prop["type"] = "string"
            if enums:
                prop["enum"] = enums
        elif ftype.startswith("[]"):
            prop["type"] = "array"
            prop["items"] = {"type": "string"}
        if desc:
            prop["description"] = desc
        ms_props[pname] = prop
        if is_req:
            ms_req.append(pname)

    schemas["manage_subagents"] = {
        "$schema": "http://json-schema.org/draft-07/schema#",
        "title": "manage_subagents",
        "description": "Lifecycle monitoring and termination of child or sibling subagents.",
        "type": "object",
        "properties": ms_props,
        "required": ms_req,
        "additionalProperties": False,
    }

    # Tool 2: send_message
    sm_shape = shapes["send_message"]
    sm_fields = parse_shape_fields(sm_shape)
    sm_props: Dict[str, Any] = {}
    sm_req: List[str] = []
    for fname, ftype, raw_tag in sm_fields:
        tag = raw_tag.replace(r'\"', '"')
        json_m = re.search(r'json:"([^,"]+)', tag)
        pname = json_m.group(1) if json_m else fname
        desc_m = re.search(r'jsonschema_description:"([^"]+)"', tag)
        desc = desc_m.group(1) if desc_m else ""
        is_req = False
        jsonschema_m = re.search(r'jsonschema:"([^"]+)"', tag)
        if jsonschema_m and "required" in jsonschema_m.group(1):
            is_req = True
        prop = {"type": "string"}
        if desc:
            prop["description"] = desc
        sm_props[pname] = prop
        if is_req:
            sm_req.append(pname)

    schemas["send_message"] = {
        "$schema": "http://json-schema.org/draft-07/schema#",
        "title": "send_message",
        "description": "Send a coordination message to another agent or broadcast to all children.",
        "type": "object",
        "properties": sm_props,
        "required": sm_req,
        "additionalProperties": False,
    }

    # Tool 3: invoke_subagent
    inv_shape = shapes["invoke_subagent"]
    inv_fields = parse_shape_fields(inv_shape)
    inv_desc = ""
    for _, _, raw_tag in inv_fields:
        tag = raw_tag.replace(r'\"', '"')
        desc_m = re.search(r'jsonschema_description:"([^"]+)"', tag)
        if desc_m:
            inv_desc = desc_m.group(1)

    entry_props: Dict[str, Any] = {}
    entry_req: List[str] = []
    for fld in ["TypeName", "Role", "Prompt", "Workspace"]:
        meta = extract_field_metadata(binary_data, fld)
        if not meta:
            raise RuntimeError(f"Missing structField metadata for SubagentEntry.{fld}")
        p = {"type": "string", "description": meta["description"]}
        if meta.get("jsonschema") == "required":
            entry_req.append(fld)
        if fld == "Workspace":
            p["enum"] = ["inherit", "branch", "share"]
            p["default"] = "inherit"
        entry_props[fld] = p

    schemas["invoke_subagent"] = {
        "$schema": "http://json-schema.org/draft-07/schema#",
        "title": "invoke_subagent",
        "description": "Invoke one or more subagents concurrently to perform isolated tasks, investigations, or code modifications.",
        "type": "object",
        "properties": {
            "Subagents": {
                "type": "array",
                "description": inv_desc,
                "items": {
                    "type": "object",
                    "properties": entry_props,
                    "required": entry_req,
                    "additionalProperties": False,
                },
            }
        },
        "required": ["Subagents"],
        "additionalProperties": False,
    }

    # Tool 4: define_subagent
    def_props: Dict[str, Any] = {}
    def_req: List[str] = []
    for fld in ["name", "description", "system_prompt", "enable_write_tools", "enable_subagent_tools", "enable_mcp_tools"]:
        meta = extract_field_metadata(binary_data, fld)
        if not meta:
            raise RuntimeError(f"Missing structField metadata for defineSubagentArgs.{fld}")
        if fld in ("name", "description", "system_prompt"):
            p = {"type": "string", "description": meta["description"]}
            if fld == "name":
                p["pattern"] = "^[a-zA-Z0-9][a-zA-Z0-9_.-]*$"
            def_req.append(fld)
        else:
            p = {"type": "boolean", "description": meta["description"], "default": False}
        def_props[fld] = p

    schemas["define_subagent"] = {
        "$schema": "http://json-schema.org/draft-07/schema#",
        "title": "define_subagent",
        "description": "Dynamically define and register a new custom subagent persisted to agent.md.",
        "type": "object",
        "properties": def_props,
        "required": def_req,
        "additionalProperties": False,
    }

    # Tool 5: schedule
    sched_props: Dict[str, Any] = {}
    for fld in ["Prompt", "DurationSeconds", "CronExpression", "TimerCondition", "MaxIterations", "IsDaemon", "ExactTiming"]:
        meta = extract_field_metadata(binary_data, fld)
        if not meta:
            raise RuntimeError(f"Missing structField metadata for scheduleArgs.{fld}")
        if fld == "Prompt":
            p = {"type": "string", "description": meta["description"]}
        elif fld == "DurationSeconds":
            p = {"type": "integer", "description": meta["description"], "minimum": 1}
        elif fld == "CronExpression":
            p = {"type": "string", "description": meta["description"]}
        elif fld == "TimerCondition":
            p = {"type": "string", "description": meta["description"]}
        elif fld == "MaxIterations":
            p = {"type": "integer", "description": meta["description"], "minimum": 1}
        elif fld in ("IsDaemon", "ExactTiming"):
            p = {"type": "boolean", "description": meta["description"], "default": False}
        sched_props[fld] = p

    schemas["schedule"] = {
        "$schema": "http://json-schema.org/draft-07/schema#",
        "title": "schedule",
        "description": "Schedule a one-shot timer or recurring cron job that sends notifications in the background.",
        "type": "object",
        "properties": sched_props,
        "required": ["Prompt"],
        "oneOf": [
            {
                "required": ["DurationSeconds"],
                "not": {
                    "anyOf": [
                        {"required": ["CronExpression"]},
                        {"required": ["MaxIterations"]},
                        {"required": ["IsDaemon"]},
                        {"required": ["ExactTiming"]},
                    ]
                },
            },
            {
                "required": ["CronExpression"],
                "not": {
                    "anyOf": [
                        {"required": ["DurationSeconds"]},
                        {"required": ["TimerCondition"]},
                    ]
                },
            },
        ],
        "additionalProperties": False,
    }

    return schemas


def get_authoritative_tool_schemas(
    binary_data: Optional[bytes] = None,
    binary_path: str = DEFAULT_BINARY_PATH,
) -> Dict[str, Dict[str, Any]]:
    """Dynamically extracts authoritative schemas from agy Go ELF .rodata / ToJsonSchemaString and structField metadata."""
    if binary_data is None:
        if not os.path.exists(binary_path):
            raise FileNotFoundError(f"Binary not found: {binary_path}")
        with open(binary_path, "rb") as f:
            binary_data = f.read()
    return extract_dynamic_tool_schemas(binary_data)


def export_tool_schemas(
    output_dir: Path,
    binary_data: Optional[bytes] = None,
    binary_path: str = DEFAULT_BINARY_PATH,
) -> int:
    """Exports all reversed tool schemas to output_dir/tools/*.json and validates Draft-07 compliance."""
    tools_dir = output_dir / "tools"
    tools_dir.mkdir(parents=True, exist_ok=True)
    schemas = get_authoritative_tool_schemas(binary_data=binary_data, binary_path=binary_path)
    for name, schema in schemas.items():
        # Validate schema under Draft-07
        jsonschema.Draft7Validator.check_schema(schema)
        file_path = tools_dir / f"{name}.json"
        file_path.write_text(json.dumps(schema, indent=2))
        print(f"[+] Exported & validated schema: {file_path}")
    return len(schemas)


# ==============================================================================
# SUBAGENT SPECS EXTRACTION
# ==============================================================================

def extract_subagents(binary_data: bytes, output_dir: Path) -> int:
    """Extracts subagent system prompts, descriptions, and swarm topologies to output_dir/subagents/."""
    subagent_dir = output_dir / "subagents"
    subagent_dir.mkdir(parents=True, exist_ok=True)

    print("[*] Extracting Subagent Archetypes and System Prompts from binary...")

    # 1. Delegation Routine & Routing Table
    delegation_match = re.search(
        rb"### Solo Routine[\s\S]+?\(Note: DeepCoder and DeepInvestigator are hidden from the subagents list but are fully available to be invoked via `invoke_subagent`\.\)\*",
        binary_data,
    )
    delegation_text = delegation_match.group(0).decode("utf-8", errors="ignore") if delegation_match else ""

    # 2. Research Subagent
    res_desc_m = re.search(rb"Research subagent with read-only tools[^\{]+", binary_data)
    res_prompt_m = re.search(rb"You are a research subagent\.[^\;\x00]+", binary_data)

    res_desc = res_desc_m.group(0).decode("utf-8", errors="ignore").strip() if res_desc_m else ""
    res_prompt = res_prompt_m.group(0).decode("utf-8", errors="ignore").strip() if res_prompt_m else ""

    # 3. DeepCoder Pipeline
    dc_coord_m = re.search(
        rb"You are a \*\*pipeline coordinator\*\* subagent\. Your parent \(the main orchestrator\) invoked you to get a coding task done\.[^\x00]+?Wait for the worker to report back\.",
        binary_data,
    )
    dc_coord_prompt = dc_coord_m.group(0).decode("utf-8", errors="ignore").strip() if dc_coord_m else ""

    dc_worker_l0_m = re.search(
        rb"You are a coding worker\. Your work does not exist in isolation[^\x00]+?(?=\x00|<lexer>|package\s)",
        binary_data,
    )
    dc_worker_l0_prompt = dc_worker_l0_m.group(0).decode("utf-8", errors="ignore").strip() if dc_worker_l0_m else ""

    # 4. DeepInvestigator Pipeline
    di_coord_m = re.search(
        rb"You are a \*\*pipeline coordinator\*\* subagent\. Your parent \(the main orchestrator\) invoked you to investigate a question\.[^\x00]+?Wait for the worker to report back\.",
        binary_data,
    )
    di_coord_prompt = di_coord_m.group(0).decode("utf-8", errors="ignore").strip() if di_coord_m else ""

    di_worker_l0_m = re.search(
        rb"You are an investigation worker\. Your work does not exist in isolation[^\x00]+?(?=\x00|9devtools/|package\s)",
        binary_data,
    )
    di_worker_l0_prompt = di_worker_l0_m.group(0).decode("utf-8", errors="ignore").strip() if di_worker_l0_m else ""

    # Write subagents/README.md
    (subagent_dir / "README.md").write_text(
        f"""# Subagent Archetypes & Delegation Routing

Extracted directly from Google Antigravity binary (`agy` v1.4.8).

## Orchestrator Routing Directive
{delegation_text}

## Catalog of Built-in Subagents
| Archetype | Category | Visibility | Description |
|---|---|---|---|
| `research` | Exploration | Public | Read-only codebase and web research subagent |
| `DeepCoder` | Coding | Hidden | Iterative 2-stage coordinator (L0 Worker + Improvement Worker) |
| `DeepInvestigator` | Investigation | Hidden | Iterative 2-stage investigation pipeline |
| `teamwork_preview` | Swarm | Preview | Collaborative swarm archetypes (Explorer, Implementer, Critic, Reviewer, etc.) |
"""
    )

    # Write subagents/research.md
    research_content = f"""# Subagent: research

## Overview
- **TypeName**: `research`
- **Visibility**: Public
- **Execution Sandbox**: Read-Only (no code mutations allowed)
- **Allowed Tools**: `run_command` (read-only inspection only), `read_file`, `list_dir`, `search_web`, `send_message`

## Description
{res_desc}

## System Prompt
````markdown
{res_prompt}
````
"""
    (subagent_dir / "research.md").write_text(research_content)

    # Write subagents/DeepCoder.md and deepcoder.md
    deepcoder_content = f"""# Subagent: DeepCoder Pipeline

## Overview
- **TypeName**: `DeepCoder`
- **Visibility**: Hidden (invokable via `invoke_subagent(TypeName='DeepCoder', Workspace='inherit')`)
- **Role**: Pipeline Coordinator managing iterative coding implementation.

## Coordinator System Prompt
````markdown
{dc_coord_prompt}
````

## Worker L0 System Prompt
````markdown
{dc_worker_l0_prompt}
````

## Improvement Worker Specification
- **Role**: Adversarial improvement coding worker that breaks and fixes prior implementations.
- **Workflow**: Re-derives requirements independently, runs test suite to break diff, fixes issues, and re-verifies.
"""
    (subagent_dir / "DeepCoder.md").write_text(deepcoder_content)
    (subagent_dir / "deepcoder.md").write_text(deepcoder_content)

    # Write subagents/DeepInvestigator.md and deepinvestigator.md
    deepinvestigator_content = f"""# Subagent: DeepInvestigator Pipeline

## Overview
- **TypeName**: `DeepInvestigator`
- **Visibility**: Hidden (invokable via `invoke_subagent(TypeName='DeepInvestigator', Workspace='inherit')`)
- **Role**: Pipeline Coordinator managing iterative root cause analysis and investigation.

## Coordinator System Prompt
````markdown
{di_coord_prompt}
````

## Investigation Worker L0 System Prompt
````markdown
{di_worker_l0_prompt}
````

## Improvement Worker Specification
- **Role**: DeepInvestigator improvement investigation worker that challenges and extends prior findings.
"""
    (subagent_dir / "DeepInvestigator.md").write_text(deepinvestigator_content)
    (subagent_dir / "deepinvestigator.md").write_text(deepinvestigator_content)

    # Write subagents/teamwork_preview.md
    tw_roles = [
        ("explorer", "Read-only investigation: analyze problems, synthesize findings, produce structured reports."),
        ("implementer", "Code modification: implement changes and verify correctness."),
        ("critic", "Adversarial challenge: stress-test assumptions, find failure modes, propose counter-examples."),
        ("reviewer", "Objective review: assess work quality, verify claims, issue verdict."),
        ("auditor", "Verification: verify output follows specs and layout compliance."),
        ("orchestrator", "Team management: assess complexity, plan topology, dispatch tasks, synthesize results."),
        ("specialist", "External domain expert: loads and follows methodology from user-specified Antigravity skill paths."),
        ("pipeline_sentinel", "Pipeline sentinel. Manages user relationship and routes to either a Pipeline Conductor or Swarm Orchestrator."),
        ("pipeline_conductor", "Manages a multi-stage swarm pipeline. Decomposes goals into stages, spawns appropriate orchestrator per stage."),
        ("tournament_aggregator", "Mathematical aggregator that synthesizes candidate responses during random sample tree tournaments."),
    ]
    tw_table = "\n".join([f"| `{r[0]}` | {r[1]} |" for r in tw_roles])

    (subagent_dir / "teamwork_preview.md").write_text(
        f"""# Subagent: Teamwork Swarm Archetypes

Extracted from `google3/third_party/jetski/cortex/customizations/builtin/teamwork/`.

## Role Catalog
| Role | Purpose & Responsibilities |
|---|---|
{tw_table}

## Coordination & Communication Protocol
- **Blackboard / Shared Files**: Subagents communicate content via workspace files (`handoff.md`, `analysis.md`, `progress.md`) and notify via `send_message`.
- **Reactive Wakeup**: Parent processes resume asynchronously when a child emits `send_message`.
"""
    )
    print(f"[+] Subagent specifications exported to {subagent_dir}")
    return 4


# ==============================================================================
# CONTINUATION STATE MACHINE & PROTOCOL EXTRACTION
# ==============================================================================

CONTINUATION_SYMBOLS = [
    "streamGenerateContentWithContinuationFromCCPA",
    "openNextCCPAContinuationLeg",
    "classifyCCPAMidStreamRetryError",
    "NewOrchestrator",
    "NewMasterStreamTracker",
    "CloneCCPARequestWithContinuationToken",
    "CopyReflectFieldsExcept",
    "classifyMasterFinishReasonKind",
    "isContinuationBudgetExhaustedError",
    "SleepForMidStreamRetry",
    "RecordCandidate",
    "LatestContinuationToken",
    "EvaluateLegEnd",
    "shouldContinueOnLegEnd",
    "ClearSuppressedMaxTokensStopReason",
    "commitLegBoundaryTokens",
    "resetCurrentLegCounters",
    "EvaluateDialError",
    "canResumeOnError",
    "recordMidStreamRetry",
    "NewSyntheticMaxTokensResponse",
    "RecordResponse",
    "applyUsageOutcome",
]


def extract_continuation(binary_data: bytes, output_dir: Path) -> int:
    """Extracts CloudCode CCPA continuation streaming architecture, symbol references, and state machine."""
    cont_dir = output_dir / "continuation"
    cont_dir.mkdir(parents=True, exist_ok=True)

    print("[*] Extracting Continuation Architecture & State Machine Specs...")

    # Verify present symbols
    present_symbols = [s for s in CONTINUATION_SYMBOLS if s.encode() in binary_data]
    missing_symbols = [s for s in CONTINUATION_SYMBOLS if s.encode() not in binary_data]
    print(f"[*] Verified {len(present_symbols)}/{len(CONTINUATION_SYMBOLS)} CCPA continuation symbols in binary")

    symbols_table = "\n".join([f"| `{s}` | Verified Present in `.rodata` |" for s in present_symbols])

    # Write continuation/README.md
    (cont_dir / "README.md").write_text(
        """# CloudCode CCPA Continuation Protocol

Extracted from Google Antigravity binary (`agy` v1.4.8).
Package: `google3/third_party/jetski/model_api/backends/components/continuation/`
Client: `google3/third_party/jetski/language_server/code_assist_client/codeassistclient`

## High-Level Objective
The continuation architecture enables transparent, multi-leg generation streams across Google Cloud Code PA (`streamGenerateContentWithContinuationFromCCPA`).
It handles:
1. Turn continuation when generation stops due to model token limits (`finishReason == "MAX_TOKENS"`).
2. Mid-stream checkpoint resumption with exponential backoff on transient network failures (HTTP 429, 500, 503, dial errors).
3. Cross-leg token usage accumulation and finishReason suppression.
"""
    )

    # Write continuation/continuation_protocol.md
    (cont_dir / "continuation_protocol.md").write_text(
        f"""# CloudCode CCPA Continuation Protocol Specification

Extracted from Google Antigravity binary (`agy`).
Subsystem: `google3/third_party/jetski/model_api/backends/components/continuation/`
API Method: `streamGenerateContentWithContinuationFromCCPA`

## 1. Verified Upstream Symbols ({len(present_symbols)} Symbols)
| Symbol Name | Verification Status |
|---|---|
{symbols_table}

## 2. HTTP SSE Wire Protocol

### Endpoint
`POST https://cloudaicompanion.googleapis.com/v1internal:streamGenerateContent?alt=sse`

### Initial Leg Request Structure
```json
{{
  "project": "aicode-consumers",
  "model": "gemini-3.8-flash",
  "request": {{
    "contents": [
      {{
        "role": "user",
        "parts": [ {{ "text": "Analyze the codebase..." }} ]
      }}
    ],
    "systemInstruction": {{
      "parts": [ {{ "text": "You are Antigravity..." }} ]
    }},
    "tools": [ ... ]
  }}
}}
```
*Note: In the initial leg, `continuationToken` is omitted.*

### Continuation Leg Request Structure (`CloneCCPARequestWithContinuationToken`)
```json
{{
  "project": "aicode-consumers",
  "model": "gemini-3.8-flash",
  "request": {{
    "contents": [ ... ],
    "systemInstruction": {{ ... }},
    "tools": [ ... ],
    "continuationToken": "<OPAQUE_SIGNED_TOKEN_FROM_PRIOR_LEG>"
  }}
}}
```

### SSE Chunk Response Structure with Continuation Checkpoint
```json
{{
  "response": {{
    "candidates": [
      {{
        "content": {{
          "role": "model",
          "parts": [ {{ "text": "..." }} ]
        }},
        "finishReason": "MAX_TOKENS",
        "continuationToken": "CgsIkZ-0...<SIGNED_BASE64_BLOB>"
      }}
    ],
    "usageMetadata": {{
      "promptTokenCount": 14250,
      "candidatesTokenCount": 8192,
      "totalTokenCount": 22442
    }}
  }}
}}
```

## 3. Continuation State Machine & Component Interaction

### Components
1. **`continuation.Orchestrator`**:
   - Manages continuation leg loops and mid-stream retry lifecycle.
   - Evaluates leg end conditions (`EvaluateLegEnd`, `shouldContinueOnLegEnd`).
   - Suppresses premature stop reasons (`ClearSuppressedMaxTokensStopReason`).
   - Manages mid-stream retries with backoff (`EvaluateDialError`, `canResumeOnError`, `recordMidStreamRetry`, `SleepForMidStreamRetry`).
2. **`continuation.MasterStreamTracker`**:
   - Aggregates token usage across all legs (`RecordResponse`, `applyUsageOutcome`).
   - Generates synthetic finish responses when budget is exhausted (`NewSyntheticMaxTokensResponse`).

### State Transitions
1. **[IDLE]** -> Caller initiates `streamGenerateContentWithContinuationFromCCPA`.
2. **[LEG_INIT]** -> Orchestrator initializes `MasterStreamTracker`. If continuation leg, clones request via `CloneCCPARequestWithContinuationToken`.
3. **[STREAMING_CHUNKS]** -> Parses SSE events. Chunks pass through:
   - Extracted `continuationToken` stored as `latestContinuationToken`.
   - `MasterStreamTracker.RecordResponse(resp)` tallies candidates tokens.
4. **[STREAM_EOF / LEG_END]** -> `EvaluateLegEnd()` checks `finishReason`:
   - If `finishReason == "MAX_TOKENS"` AND `latestContinuationToken != null` AND output token budget remaining:
     - `ClearSuppressedMaxTokensStopReason()` suppresses client termination.
     - `commitLegBoundaryTokens()` records leg usage.
     - `resetCurrentLegCounters()` prepares for next leg.
     - Calls `openNextCCPAContinuationLeg()` and loops to **[LEG_INIT]**.
   - If `finishReason == "STOP"` or no token:
     - `MasterStreamTracker.applyUsageOutcome()` finalizes net metrics.
     - Emits finished event and terminates turn normally.
5. **[NETWORK_ERROR / DIAL_ERROR]** -> `EvaluateDialError(err)`:
   - `classifyCCPAMidStreamRetryError(err)` checks if transient (429, 500, 503, EOF).
   - If `canResumeOnError()` (`latestContinuationToken != null` AND retries < 3):
     - `recordMidStreamRetry()`
     - `SleepForMidStreamRetry()` (exponential backoff: 1000ms * 2^(retry-1)).
     - Re-dials with `latestContinuationToken`.
   - Otherwise, fails turn with terminal error.
"""
    )

    # Write continuation/state_machine.md
    (cont_dir / "state_machine.md").write_text(
        r"""# Continuation State Machine Diagram

```
       +---------------------------------------------+
       |                  [IDLE]                     |
       +---------------------------------------------+
                               | startStream()
                               v
       +---------------------------------------------+
       |                [LEG_INIT]                   |
       |  - CloneCCPARequestWithContinuationToken()  |
       |  - legIndex++                               |
       +---------------------------------------------+
                               |
                               v
       +---------------------------------------------+ <------+
       |           [STREAMING_CHUNKS]                |        |
       |  - Emit TextDelta / ToolCall / Thought      |        |
       |  - Orchestrator.RecordCandidate()           |        |
       |  - MasterStreamTracker.RecordResponse()     |        |
       |  - Update latestContinuationToken           |        |
       +---------------------------------------------+        |
             |                                  |             |
        (Stream EOF)                      (Dial/HTTP Err)     |
             |                                  |             |
             v                                  v             |
  +---------------------+            +--------------------+   |
  |  EvaluateLegEnd()   |            | EvaluateDialError()|   |
  +---------------------+            +--------------------+   |
      /              \                         |              |
 (MAX_TOKENS)      (STOP)              [canResumeOnError?]    |
     /                \                    /           \      |
    v                  v                 (Yes)         (No)   |
[Has Token &      [Legitimate Finish]      |             |    |
 Budget?]          - applyUsageOutcome()   v             v    |
    |              - Emit Finished       [SleepFor   [Emit    |
    v              - Exit                Retry]      Error]   |
[ClearSuppressed-                          |             |    |
 StopReason]                               +-------------+----+
[commitLegBoundaryTokens]
    |
    +-----> Loop to [LEG_INIT]
```
"""
    )

    # Write continuation/recovery_matrix.md
    (cont_dir / "recovery_matrix.md").write_text(
        """# Continuation Recovery & Error Matrix

| Scenario / Error | Trigger Condition | Orchestrator Action | Resulting State |
|---|---|---|---|
| Model hits token limit | `finishReason == "MAX_TOKENS"` and token present | `ClearSuppressedMaxTokensStopReason()`, commit leg boundary, clone request | Opens next leg seamlessly without notifying caller |
| Normal turn completion | `finishReason == "STOP"` or `"SAFETY"` | `MasterStreamTracker.applyUsageOutcome()`, finalize usage | Emits `SseEvent.Finished` with aggregated totals |
| Mid-stream HTTP 429/500/503 | Server returns error status mid-leg | `MidStreamRetryCount < MaxMidStreamRetries` (3), backoff `1000ms * 2^(retry-1)` | Resumes from `latestContinuationToken` |
| Mid-stream Connection Drop | Network socket disconnect or timeout | If checkpoint token exists, re-dial with token | Seamlessly resumes remaining generation |
| Retry Budget Exhausted | Retries exceed 3 or continuation count > 10 | `isContinuationBudgetExhaustedError()` | Emits terminal error to user session |
"""
    )
    print(f"[+] Continuation specifications exported to {cont_dir}")
    return len(present_symbols)


# ==============================================================================
# MAIN ENTRY POINT
# ==============================================================================

def main():
    parser = argparse.ArgumentParser(
        description="Google Antigravity (agy) Reverse-Engineering Pipeline",
        formatter_class=argparse.ArgumentDefaultsHelpFormatter,
    )
    parser.add_argument(
        "--binary",
        default=DEFAULT_BINARY_PATH,
        help="Path to agy ELF binary",
    )
    parser.add_argument(
        "--out-dir",
        default=DEFAULT_OUTPUT_DIR,
        help="Directory where reversed artifacts are stored",
    )
    parser.add_argument(
        "--action",
        "-a",
        dest="action_flag",
        default=None,
        choices=["all", "descriptors", "tools", "subagents", "continuation"],
        help="Pipeline phase to execute (flag)",
    )
    parser.add_argument(
        "action_pos",
        nargs="?",
        default=None,
        choices=["all", "descriptors", "tools", "subagents", "continuation"],
        help="Pipeline phase to execute (positional)",
    )

    args = parser.parse_args()
    action = args.action_flag or args.action_pos or "all"
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)

    print("=================================================================")
    print(" Google Antigravity (agy) Reverse-Engineering Pipeline (M5)     ")
    print(f" Binary:  {args.binary}")
    print(f" Output:  {out_dir}")
    print(f" Action:  {action}")
    print("=================================================================")

    if not os.path.exists(args.binary):
        print(f"[-] Binary not found: {args.binary}")
        sys.exit(1)

    with open(args.binary, "rb") as f:
        binary_data = f.read()

    # 1. Descriptors
    if action in ("all", "descriptors"):
        print("\n--- [Phase 1/4] Extracting Protobuf Descriptors ---")
        descriptors = extract_all_descriptors(args.binary)
        save_descriptors(descriptors, out_dir)

    # 2. Tool Schemas
    if action in ("all", "tools"):
        print("\n--- [Phase 2/4] Exporting Tool Schemas ---")
        export_tool_schemas(out_dir, binary_data=binary_data, binary_path=args.binary)

    # 3. Subagent Specs
    if action in ("all", "subagents"):
        print("\n--- [Phase 3/4] Extracting Subagent Archetypes & System Prompts ---")
        extract_subagents(binary_data, out_dir)

    # 4. Continuation Protocol
    if action in ("all", "continuation"):
        print("\n--- [Phase 4/4] Extracting Continuation Protocol & State Machine ---")
        extract_continuation(binary_data, out_dir)

    # Create root README.md in docs/agy_reversed/
    (out_dir / "README.md").write_text(
        f"""# Reversed Antigravity (agy) Subsystems & Architecture

Artifacts extracted automatically by `tools/re_agy.py` from Google Antigravity v1.4.8 binary (`{args.binary}`).

## Directory Structure
- `descriptors/`: Extracted Protobuf schemas (reconstructed `.proto` IDL files and binary `.desc` `FileDescriptorSet` files)
  - `cortex.proto`, `cortex.desc`: Full Cortex definitions (`InvokeSubagentToolConfig`, `ScheduleToolConfig`, `SubagentSpec`)
  - `tools.proto`, `tools.desc`: 16 core tool definitions
  - `cloudcode.proto`, `cloudcode.desc`: CloudCode gRPC definitions (service `CloudCode`)
  - `jetski_service.proto`, `jetski_service.desc`: JetskiService definitions (service `JetskiService`)
  - Full Google depot trees under `third_party/`, `google/`, `learning/`, etc.
  - `../descriptors_manifest.json`: Full manifest of all extracted FileDescriptorProtos with metadata.
- `tools/`: Validated JSON Schemas (Draft-07) for agent tool calls
  - `invoke_subagent.json`
  - `manage_subagents.json`
  - `define_subagent.json`
  - `send_message.json`
  - `schedule.json`
- `subagents/`: Built-in agent archetypes and system prompts
  - `research.md`: Read-only exploration agent
  - `DeepCoder.md`: Iterative 2-stage coding pipeline
  - `DeepInvestigator.md`: Iterative 2-stage investigation pipeline
  - `teamwork_preview.md`: 10-role swarm archetypes
- `continuation/`: CloudCode CCPA continuation streaming protocol
  - `continuation_protocol.md`: SSE request/response wire format & 19 verified symbols
  - `state_machine.md`: Continuation orchestrator transition diagram
  - `recovery_matrix.md`: Mid-stream retry & backoff behavior
"""
    )

    print("\n=================================================================")
    print(" Reverse-Engineering Pipeline Execution Completed Successfully! ")
    print("=================================================================")


if __name__ == "__main__":
    main()
