from unittest.mock import patch
from pathlib import Path
import hashlib
import tempfile
import unittest
from subprocess import CompletedProcess
import device_smoke as d

def response(stdout=b"",stderr=b"",code=0):
    return CompletedProcess([],code,stdout,stderr)

class Readback(unittest.TestCase):
    def test_optional_absence_only(self):
        p="/data/user_de/0/org.miancak.keyboard/shared_prefs"
        with patch.object(d,"snapshot_command",return_value=response(stderr=f"find: {p}: No such file or directory\n".encode(),code=1)):
            self.assertEqual(d.snapshot_root(p,optional=True),[])
            with self.assertRaisesRegex(d.ops.ReleaseError,"DATA_ENUMERATION"):
                d.snapshot_root(p,optional=False)
        with patch.object(d,"snapshot_command",return_value=response(stderr=b"Permission denied\n",code=1)):
            with self.assertRaisesRegex(d.ops.ReleaseError,"DATA_ENUMERATION"):
                d.snapshot_root(p,optional=True)
    def test_path_controls(self):
        p="/data/user/0/app"
        for path in ("evil","/data/user/0/app/../x","/data/user/0/app/x\nsecond"):
            with patch.object(d,"snapshot_command",return_value=response(path.encode()+b"\0")):
                with self.assertRaisesRegex(d.ops.ReleaseError,"DATA_PATH"):
                    d.snapshot_root(p,optional=False)
    def test_exact_bytes_and_reject_failed_remote_read(self):
        paths=["/data/user/0/org.miancak.keyboard/files/rime/user/pinyin_simp.userdb/CURRENT",
               "/data/user/0/org.miancak.keyboard/shared_prefs/preference.xml",
               "/data/user_de/0/org.miancak.keyboard/shared_prefs/direct.xml"]
        data=b"\x00\xff\r\n"
        def read(*args):
            if args[0]=="find":
                return response(next(p for p in paths if p.startswith(args[1]+"/")).encode()+b"\0")
            return response(data)
        with tempfile.TemporaryDirectory() as tmp, patch.object(d,"RESULTS",Path(tmp)), patch.object(d,"adb",return_value=b"shell_v2"):
            with patch.object(d,"snapshot_command",side_effect=read):
                self.assertEqual(d.snapshot("baseline")[paths[0]],dict(bytes=4,sha256=hashlib.sha256(data).hexdigest()))
            with patch.object(d,"snapshot_command",side_effect=lambda *a: read(*a) if a[0]=="find" else response(b"Permission denied",b"denied",1)):
                with self.assertRaisesRegex(d.ops.ReleaseError,"DATA_READ"):
                    d.snapshot("rejected")
                self.assertFalse((Path(tmp)/"rejected.json").exists())

    def test_legacy_survives_extra_wanxiang_but_detects_mutation_or_loss(self):
        prefix="/data/user/0/org.miancak.keyboard/files/rime/user/"
        original=prefix+"pinyin_simp.userdb/CURRENT"
        new=prefix+"wanxiang.userdb/CURRENT"
        records={original:dict(bytes=14,sha256="0"*64)}
        d.require_legacy_rime_preserved(records,{**records,new:dict(bytes=14,sha256="2"*64)})
        with self.assertRaisesRegex(d.ops.ReleaseError,"ON_FIRST_USE"):
            d.require_legacy_rime_preserved(records,{original:dict(bytes=14,sha256="1"*64)})
        with self.assertRaisesRegex(d.ops.ReleaseError,"AFTER_REBOOT"):
            d.require_legacy_rime_preserved(records,{new:dict(bytes=14,sha256="2"*64)},after_reboot=True)



if __name__ == "__main__":
    from pathlib import Path
    import sys
    sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
    from run_with_timeout import guard_script
    guard_script(__file__)
    unittest.main()
