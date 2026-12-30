from pathlib import Path
import tempfile, subprocess, shutil, zipfile, json

# Disposable loopback fixture only; never writes to the project server directory.
with tempfile.TemporaryDirectory(prefix="hyex-audit-pack-") as tmp:
    d = Path(tmp)
    mods = d / "mods"
    images = mods / "HyEssentialsX/holograms/images"
    images.mkdir(parents=True)
    png = Path("src/main/resources/scoreboard/HyEssentialsX.png").read_bytes()
    (images / "kept.png").write_bytes(png)
    plugin = Path("build/libs/hyessentialsx-dev.jar")
    with zipfile.ZipFile(plugin) as jar:
        manifest = json.loads(jar.read("manifest.json"))
    shutil.copy2(plugin, mods)
    pack = mods / "HyEssentialsX_Assets.zip"
    backup = d / "HyEssentialsX-backups/HyEssentialsX_Assets.zip.previous"
    stale = dict(Name="HyEssentialsX_Assets", Group="xyz.thelegacyvoyage.hyessentialsx.assets",
                 Version=manifest["Version"], ServerVersion="^0.8.1", IncludesAssetPack=True)

    def boot(label):
        log = d / (label + ".log")
        with log.open("wb") as output:
            result = subprocess.run([
                "java", "-Xmx4G", "-jar", str(Path("libs/HytaleServer.jar").absolute()),
                "--assets", str(Path("server/Assets.zip").absolute()), "--disable-sentry",
                "--auth-mode", "offline", "--bind", "127.0.0.1:15589", "--boot-command", "stop"
            ], cwd=d, stdout=output, stderr=subprocess.STDOUT, timeout=90)
        text = log.read_text(errors="replace")
        assert result.returncode == 0 and "Shutdown completed" in text, label + ": boot failed"
        assert "Enabled plugin xyz.thelegacyvoyage:HyEssentialsX" in text, label + ": plugin failed"
        return text

    def make_stale():
        with zipfile.ZipFile(pack) as source:
            entries = {name: source.read(name) for name in source.namelist()}
        entries["manifest.json"] = json.dumps(stale).encode()
        with zipfile.ZipFile(pack, "w") as target:
            for name, content in entries.items():
                target.writestr(name, content)

    with zipfile.ZipFile(pack, "w") as target:
        target.writestr("manifest.json", json.dumps(stale))
        for name in ["Kept", "Missing"]:
            target.writestr(f"Common/Characters/HologramService/HyEssentialsX_Hologram_Image_{name}.png", png)
    original = pack.read_bytes()
    text = boot("refresh")
    assert "older server version" not in text
    assert backup.read_bytes() == original, "Previous ZIP was not preserved byte-for-byte"
    assert "removes 1 custom texture" in text, "Missing-source removal not reported"
    with zipfile.ZipFile(pack) as archive:
        assert json.loads(archive.read("manifest.json"))["ServerVersion"] == manifest["ServerVersion"]
        names = archive.namelist()
        assert any("Image_Kept.png" in name for name in names)
        assert not any("Image_Missing.png" in name for name in names)

    current = pack.read_bytes()
    boot("unchanged")
    assert pack.read_bytes() == current and backup.read_bytes() == original
    make_stale()
    before = pack.read_bytes()
    saved_backup = backup.read_bytes()
    (images / "broken.png").write_bytes(b"not an image")
    text = boot("corrupt-source")
    assert pack.read_bytes() == before, "Corrupt source replaced existing ZIP"
    assert backup.read_bytes() == saved_backup, "Failed generation replaced recovery backup"
    assert "Failed to generate assets zip" in text
    (images / "broken.png").unlink()

    (images / "kept.png").unlink()
    text = boot("intentional-deletion")
    assert backup.read_bytes() == before
    with zipfile.ZipFile(pack) as archive:
        assert not any("Image_Kept.png" in name for name in archive.namelist())
    assert "removes 1 custom texture" in text
    assert len(list(backup.parent.iterdir())) == 1, "Expected one retained backup"

    pack.unlink()
    (images / "restored.png").write_bytes(png)
    text = boot("missing-pack")
    assert "Loaded pack: xyz.thelegacyvoyage.hyessentialsx.assets:HyEssentialsX_Assets" in text
    assert "1 images registered, 1 loaded" in text
    (images / "restored.png").unlink()
    pack.unlink()
    images.rmdir()
    boot("initial-empty")
    assert pack.is_file(), "Initial empty source folder did not produce an asset pack"
    print("PASS: stale refresh, unchanged restart, missing pack recovery, byte-exact recovery backup, corrupt-source refusal, intentional deletion, initial empty boot")
