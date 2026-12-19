import subprocess
import tempfile
import unittest
from pathlib import Path

from classfile import ClassInfo, invoked_indices, lookup, read_class
from runtime import mojang_members
from symbols import mixin_refs, selector


class SymbolsTest(unittest.TestCase):
    def test_empty_optional_still_links_the_old_method_handle(self):
        # The 4.0.2 regression references a method only through invokedynamic.
        with tempfile.TemporaryDirectory() as tmp:
            source = Path(tmp, "Welcome.java")
            source.write_text("""
                package net.minecraft;
                class class_2561 {}
                class class_3222 {
                    void method_43496(class_2561 msg) {}
                }
                class Welcome {
                    void notify(class_3222 player) {
                        java.util.Optional.<class_2561>empty().ifPresent(player::method_43496);
                    }
                }
            """, encoding="utf8")
            subprocess.run(["javac", "-d", tmp, str(source)], check=True)
            info = read_class(Path(tmp, "net/minecraft/Welcome.class").read_bytes())
        self.assertIn(("net/minecraft/class_3222", "method_43496", "(Lnet/minecraft/class_2561;)V"),
                      info.references)

    def test_inherited_methods_exact_types_and_constructors(self):
        types = {
            "Parent": ClassInfo("Parent", [], {("send", "(Z)V"): 1, ("<init>", "()V"): 1}, set(), [], 0),
            "Player": ClassInfo("Player", ["Parent"], {}, set(), [], 0),
        }
        self.assertTrue(lookup(types.get, "Player", "send", "(Z)V"))
        self.assertFalse(lookup(types.get, "Player", "send", "()V"))
        self.assertFalse(lookup(types.get, "Player", "<init>", "()V"))
        self.assertFalse(lookup(types.get, "Missing", "", ""))

    def test_refmap_and_accessor(self):
        mixin = ClassInfo("Access", [], {("read", "()I"): 1}, set(), [
            ("", "Lx/Mixin;", {"value": ["Lnet/minecraft/Root;"]}),
            ("read", "Lx/Accessor;", {"value": "state"}),
        ], 0)
        self.assertIn(("net/minecraft/Root", "f_42_", "I"), set(mixin_refs(mixin, {"state": "f_42_:I"})))
        self.assertEqual(("A", "m", "([I)V"), selector("B", "LA;m([I)V"))

    def test_official_overloads(self):
        mapped = mojang_members(["  1:4:void send(java.lang.String,boolean) -> a", "  int state -> a"])
        self.assertEqual("send", mapped["a", "(Ljava/lang/String;Z)V"])
        self.assertEqual("state", mapped["a", "I"])

    def test_invocations_skip_switch_tables_wide_and_bootstrap_operands(self):
        # Include opcode-like bytes in data. Only the two real calls count.
        code = bytes.fromhex(
            "aa 000000 000000b6 00000001 00000001 000000b7 "
            "b8 0012 ab 000000b8 00000001 000000b9 000000b6 "
            "c4 84 00b6 00b8 ba 00b7 0000 b9 0024 0100 b1")
        self.assertEqual([0x12, 0x24], list(invoked_indices(code)))

    def test_mixin_invoke_requires_a_call_in_the_selected_method(self):
        mixin = ClassInfo("Hook", [], {}, set(), [
            ("", "Lx/Mixin;", {"value": ["Lnet/minecraft/Runner;"]}),
            ("before", "Lx/Inject;", {"method": ["run()V"], "at": [
                ("Lx/At;", {"value": "INVOKE", "target": "Lnet/minecraft/Store;save()V"})]}),
        ], 0)
        calls = []
        list(mixin_refs(mixin, {}, calls))
        self.assertEqual([("Hook", ("net/minecraft/Runner", "run", "()V"),
                           ("net/minecraft/Store", "save", "()V"))], calls)
