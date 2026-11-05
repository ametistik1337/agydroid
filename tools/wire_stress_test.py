#!/usr/bin/env python3
"""
tools/wire_stress_test.py - Empirical Adversarial Stress Harness for Wire Parsing & Binary Rejection
Milestone M5 Iteration 2 Gate Verification (challenger_m5_it2_1).
"""

import os
import sys
import tempfile
import subprocess
import json
from pathlib import Path
from typing import List, Tuple

# Import re_agy wire parsing functions
sys.path.insert(0, str(Path(__file__).parent))
from re_agy import (
    parse_single_fd_len,
    read_varint,
    extract_all_descriptors,
    extract_dynamic_tool_schemas,
    VALID_FDS_FIELDS,
    VALID_SYNTAX_VALUES,
    FileDescriptorProto,
    FileDescriptorSet,
    DEFAULT_BINARY_PATH,
)

def encode_varint(val: int) -> bytes:
    res = bytearray()
    while val >= 0x80:
        res.append((val & 0x7F) | 0x80)
        val >>= 7
    res.append(val & 0x7F)
    return bytes(res)

def make_field(fn: int, wt: int, payload: bytes) -> bytes:
    tag = encode_varint((fn << 3) | wt)
    if wt == 0:
        return tag + payload
    elif wt == 2:
        return tag + encode_varint(len(payload)) + payload
    else:
        return tag + payload

class WireStressHarness:
    def __init__(self):
        self.passed = 0
        self.failed = 0
        self.results = []

    def log(self, test_name: str, passed: bool, detail: str = ""):
        status = "PASS" if passed else "FAIL"
        if passed:
            self.passed += 1
        else:
            self.failed += 1
        msg = f"[{status}] {test_name}: {detail}"
        self.results.append((test_name, passed, detail))
        print(msg)

    # --------------------------------------------------------------------------
    # 1. Boundary Edge Cases
    # --------------------------------------------------------------------------
    def test_boundary_edge_cases(self):
        print("\n--- Suite 1: Boundary Edge Cases ---")
        # Empty buffer
        sz = parse_single_fd_len(b"", 0)
        self.log("EmptyBuffer", sz == 0, f"Returned sz={sz}")

        # Start beyond buffer length
        sz = parse_single_fd_len(b"\x0a\x04test", 100)
        self.log("StartBeyondLen", sz == 0, f"Returned sz={sz}")

        # Start equal to buffer length
        sz = parse_single_fd_len(b"\x0a\x04test", 6)
        self.log("StartEqualToLen", sz == 0, f"Returned sz={sz}")

        # Minimal valid descriptor: only field 1 (name="a")
        min_fd = make_field(1, 2, b"a")
        sz = parse_single_fd_len(min_fd, 0)
        self.log("MinimalValidDescriptor", sz == len(min_fd), f"Expected {len(min_fd)}, got {sz}")

    # --------------------------------------------------------------------------
    # 2. Malformed Tags
    # --------------------------------------------------------------------------
    def test_malformed_tags(self):
        print("\n--- Suite 2: Malformed Tags ---")
        # Field number 0 is illegal in Protobuf wire format
        bad_fn0 = make_field(0, 2, b"test")
        sz = parse_single_fd_len(bad_fn0, 0)
        self.log("FieldNumberZeroRejected", sz == 0, f"Returned sz={sz}")

        # Invalid wire types: 1 (fixed64), 3 (start group), 4 (end group), 5 (fixed32), 6, 7
        for wt in [1, 3, 4, 5, 6, 7]:
            tag = (1 << 3) | wt
            data = bytes([tag, 0x01, 0x00])
            sz = parse_single_fd_len(data, 0)
            self.log(f"InvalidWireType_{wt}_Rejected", sz == 0, f"wt={wt} returned sz={sz}")

        # Disallowed / unknown field numbers in FileDescriptorProto
        for fn in [13, 16, 17, 30, 99, 500, 10000]:
            data = make_field(fn, 2, b"invalid")
            sz = parse_single_fd_len(data, 0)
            self.log(f"DisallowedField_{fn}_Rejected", sz == 0, f"fn={fn} returned sz={sz}")

    # --------------------------------------------------------------------------
    # 3. Corrupt Varints
    # --------------------------------------------------------------------------
    def test_corrupt_varints(self):
        print("\n--- Suite 3: Corrupt Varints ---")
        # Unterminated varints (MSB set up to EOF)
        for count in [1, 2, 5, 10, 50]:
            data = b"\x80" * count
            sz = parse_single_fd_len(data, 0)
            self.log(f"UnterminatedVarint_Len{count}", sz == 0, f"Returned sz={sz}")

        # Tag followed by unterminated length varint
        data = bytes([(1 << 3) | 2]) + b"\x80\x80\x80"
        sz = parse_single_fd_len(data, 0)
        self.log("UnterminatedLengthVarint", sz == 0, f"Returned sz={sz}")

        # Tag for varint field (e.g. edition fn 14 wt 0) followed by unterminated varint
        data = bytes([(14 << 3) | 0]) + b"\x80\x80"
        sz = parse_single_fd_len(data, 0)
        self.log("UnterminatedFieldValueVarint", sz == 0, f"Returned sz={sz}")

    # --------------------------------------------------------------------------
    # 4. Truncated Payloads
    # --------------------------------------------------------------------------
    def test_truncated_payloads(self):
        print("\n--- Suite 4: Truncated Payloads & Deserialization Safety ---")
        # Field 1 (name): declared length 50, but only 5 bytes present
        tag1 = encode_varint((1 << 3) | 2)
        trunc_name = tag1 + encode_varint(50) + b"short"
        sz = parse_single_fd_len(trunc_name, 0)
        # Verify that slicing chunk rodata[start : start + sz] safely fails deserialization
        chunk = trunc_name[:sz]
        fd = FileDescriptorProto()
        parse_failed = False
        try:
            fd.ParseFromString(chunk)
        except Exception:
            parse_failed = True
        self.log("TruncatedNameSafelyFailsProtoParsing", parse_failed, f"Parse failed: {parse_failed}")

        # Field 12 (syntax): declared length 50, but truncated
        tag12 = encode_varint((12 << 3) | 2)
        valid_name = make_field(1, 2, b"test.proto")
        trunc_stx = valid_name + tag12 + encode_varint(50) + b"proto3"
        sz_stx = parse_single_fd_len(trunc_stx, 0)
        # Field 12 wire parser explicitly enforces `off2 + length <= len(data)`
        self.log("TruncatedSyntaxFieldStopsAtBoundary", sz_stx == len(valid_name), f"Returned sz={sz_stx}, name_len={len(valid_name)}")

    # --------------------------------------------------------------------------
    # 5. Adjacent String Tables & Duplicate Singular Fields
    # --------------------------------------------------------------------------
    def test_adjacent_string_tables_and_singular_fields(self):
        print("\n--- Suite 5: Adjacent String Tables & Singular Fields ---")
        valid_name = make_field(1, 2, b"a.proto")

        # Duplicate field 1 (name)
        dup_name = valid_name + make_field(1, 2, b"b.proto")
        sz = parse_single_fd_len(dup_name, 0)
        self.log("DuplicateNameRejected", sz == len(valid_name), f"Expected {len(valid_name)}, got {sz}")

        # Duplicate field 12 (syntax)
        valid_stx = make_field(12, 2, b"proto3")
        dup_stx = valid_name + valid_stx + make_field(12, 2, b"proto2")
        expected_len = len(valid_name) + len(valid_stx)
        sz = parse_single_fd_len(dup_stx, 0)
        self.log("DuplicateSyntaxRejected", sz == expected_len, f"Expected {expected_len}, got {sz}")

        # Duplicate field 14 (edition)
        valid_ed = make_field(14, 0, encode_varint(998))
        dup_ed = valid_name + valid_ed + make_field(14, 0, encode_varint(999))
        expected_ed_len = len(valid_name) + len(valid_ed)
        sz = parse_single_fd_len(dup_ed, 0)
        self.log("DuplicateEditionRejected", sz == expected_ed_len, f"Expected {expected_ed_len}, got {sz}")

        # Adjacent string table bytes matching tag 0x62 ((12 << 3) | 2) with invalid syntax
        # e.g. "lzano-altoadigevje-og-hornnes3-website-us-west-2bomlocustomer-ocienciabonavstackarasjoketokuyamashikokuchuobond"
        corrupt_stx_str = b"lzano-altoadigevje-og-hornnes3-website-us-west-2"
        corrupt_table = valid_name + make_field(12, 2, corrupt_stx_str)
        sz = parse_single_fd_len(corrupt_table, 0)
        self.log("AdjacentStringTableSyntaxRejected", sz == len(valid_name), f"Stopped before corrupt syntax string: sz={sz}")

        # Adjacent descriptor boundary: Descriptor A immediately followed by Descriptor B
        desc_a = make_field(1, 2, b"first.proto") + make_field(12, 2, b"proto3")
        desc_b = make_field(1, 2, b"second.proto") + make_field(12, 2, b"proto2")
        consecutive = desc_a + desc_b
        sz_a = parse_single_fd_len(consecutive, 0)
        self.log("AdjacentDescriptorBoundaryRespected", sz_a == len(desc_a), f"Expected {len(desc_a)}, got {sz_a}")

    # --------------------------------------------------------------------------
    # 6. Real Binary Extraction & Exact Boundary Verification
    # --------------------------------------------------------------------------
    def test_real_binary_descriptors(self):
        print("\n--- Suite 6: Real Binary Descriptors Extraction & Syntax Verification ---")
        if not os.path.exists(DEFAULT_BINARY_PATH):
            self.log("RealBinaryExists", False, f"Not found: {DEFAULT_BINARY_PATH}")
            return

        descriptors = extract_all_descriptors(DEFAULT_BINARY_PATH)
        self.log("ExtractedDescriptorCount", len(descriptors) == 376, f"Count={len(descriptors)}")

        key_files = {
            "cloudcode.proto": ("proto3", "google/internal/cloud/code/v1internal/cloudcode.proto"),
            "descriptor.proto": ("proto2", "net/proto2/proto/descriptor.proto"),
            "user_steps.proto": ("editions", "learning/genai/api/interactions/proto/user_steps.proto"),
            "cortex.proto": ("proto3", "third_party/jetski/cortex_pb/cortex.proto"),
        }

        for short_name, (expected_stx, depot_path) in key_files.items():
            if depot_path in descriptors:
                fd, raw, off, sz = descriptors[depot_path]
                actual_stx = fd.syntax if fd.syntax else "proto2"
                match = (actual_stx == expected_stx)
                self.log(f"KeyDescriptorSyntax_{short_name}", match, f"Expected {expected_stx}, got {actual_stx}")
            else:
                self.log(f"KeyDescriptorPresent_{short_name}", False, f"Missing {depot_path}")

        # Verify all 376 descriptors deserialize cleanly
        corrupt_count = 0
        for name, (fd, raw, off, sz) in descriptors.items():
            stx = fd.syntax if fd.syntax else "proto2"
            if stx not in ("proto2", "proto3", "editions"):
                corrupt_count += 1
        self.log("All376DescriptorsCleanSyntax", corrupt_count == 0, f"Corrupted count: {corrupt_count}")

    # --------------------------------------------------------------------------
    # 7. Fake or Corrupted Binary Rejection with RuntimeError
    # --------------------------------------------------------------------------
    def test_fake_or_corrupted_binary_rejection(self):
        print("\n--- Suite 7: Fake & Corrupted Binary Rejection ---")
        re_script = Path(__file__).parent / "re_agy.py"
        temp_out = tempfile.mkdtemp(prefix="agy_test_out_")

        try:
            # 7a. Plain text dummy file (not an ELF)
            with tempfile.NamedTemporaryFile(delete=False) as f:
                f.write(b"NOT AN ELF BINARY DUMMY DATA")
                plain_dummy = f.name
            try:
                # action=tools must raise RuntimeError
                proc = subprocess.run(
                    ["python3", str(re_script), "--binary", plain_dummy, "--out-dir", temp_out, "--action", "tools"],
                    capture_output=True, text=True
                )
                is_rejected = proc.returncode != 0 and "RuntimeError" in proc.stderr
                self.log("PlainDummy_Tools_RaisesRuntimeError", is_rejected, f"RC={proc.returncode}, HasRuntimeError={'RuntimeError' in proc.stderr}")

                # action=descriptors must reject non-ELF with ValueError / non-zero RC
                proc = subprocess.run(
                    ["python3", str(re_script), "--binary", plain_dummy, "--out-dir", temp_out, "--action", "descriptors"],
                    capture_output=True, text=True
                )
                is_rejected_desc = proc.returncode != 0
                self.log("PlainDummy_Descriptors_FailsNonZero", is_rejected_desc, f"RC={proc.returncode}")

                # action=all must reject non-ELF with non-zero RC
                proc = subprocess.run(
                    ["python3", str(re_script), "--binary", plain_dummy, "--out-dir", temp_out, "--action", "all"],
                    capture_output=True, text=True
                )
                is_rejected_all = proc.returncode != 0
                self.log("PlainDummy_All_FailsNonZero", is_rejected_all, f"RC={proc.returncode}")
            finally:
                if os.path.exists(plain_dummy):
                    os.unlink(plain_dummy)

            # 7b. Truncated ELF header
            with tempfile.NamedTemporaryFile(delete=False) as f:
                f.write(b"\x7fELF\x02\x01\x01\x00\x00\x00\x00\x00")
                trunc_elf = f.name
            try:
                proc = subprocess.run(
                    ["python3", str(re_script), "--binary", trunc_elf, "--out-dir", temp_out, "--action", "tools"],
                    capture_output=True, text=True
                )
                self.log("TruncatedElf_Tools_RaisesRuntimeError", proc.returncode != 0 and "RuntimeError" in proc.stderr, f"RC={proc.returncode}")

                proc = subprocess.run(
                    ["python3", str(re_script), "--binary", trunc_elf, "--out-dir", temp_out, "--action", "descriptors"],
                    capture_output=True, text=True
                )
                self.log("TruncatedElf_Descriptors_FailsNonZero", proc.returncode != 0, f"RC={proc.returncode}")
            finally:
                if os.path.exists(trunc_elf):
                    os.unlink(trunc_elf)

            # 7c. Valid system ELF binary lacking agy shapes (/bin/true)
            proc = subprocess.run(
                ["python3", str(re_script), "--binary", "/bin/true", "--out-dir", temp_out, "--action", "tools"],
                capture_output=True, text=True
            )
            has_runtime_err = proc.returncode != 0 and "RuntimeError: Failed to extract ToJsonSchemaString shapes" in proc.stderr
            self.log("SystemElfWithoutAgyShapes_RaisesRuntimeError", has_runtime_err, f"RC={proc.returncode}")

            # action=all against /bin/true must fail with RuntimeError on tools phase
            proc = subprocess.run(
                ["python3", str(re_script), "--binary", "/bin/true", "--out-dir", temp_out, "--action", "all"],
                capture_output=True, text=True
            )
            self.log("SystemElfWithoutAgyShapes_ActionAll_RaisesRuntimeError", proc.returncode != 0 and "RuntimeError" in proc.stderr, f"RC={proc.returncode}")
        finally:
            import shutil
            shutil.rmtree(temp_out, ignore_errors=True)

    def run_all(self):
        self.test_boundary_edge_cases()
        self.test_malformed_tags()
        self.test_corrupt_varints()
        self.test_truncated_payloads()
        self.test_adjacent_string_tables_and_singular_fields()
        self.test_real_binary_descriptors()
        self.test_fake_or_corrupted_binary_rejection()

        print("\n=================================================================")
        print(f" Empirical Adversarial Stress Harness: {self.passed} PASSED, {self.failed} FAILED")
        print("=================================================================")
        return self.failed == 0

if __name__ == "__main__":
    harness = WireStressHarness()
    success = harness.run_all()
    sys.exit(0 if success else 1)
