"""从独立源码白名单构建可迁移发布包。打包前在临时工作区跑服务测试与异构宿主演练。"""
from hashlib import sha256
from pathlib import Path
from shutil import copyfile
from subprocess import run
from tempfile import TemporaryDirectory
from zipfile import ZipFile, ZIP_DEFLATED
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]


def assemble(work):
    files = {
        "LICENSE": ROOT / "LICENSE" if (ROOT/"LICENSE").is_file() else ROOT.parents[1]/"LICENSE",
        "README.md": ROOT / "BACKEND.md" if (ROOT/"BACKEND.md").is_file() else ROOT/"README.md",
    }
    for name in ("MIGRATION.md", "openapi.yaml", "backend.compose.yaml",
                 "clients/python/hotspots.py", "tools/verify_portable.py", "tools/package_backend.py",
                 "service/pom.xml", "service/Dockerfile", "service/.dockerignore",
                 "service/src/main/resources/application.properties", "service/src/main/resources/places.tsv"):
        files[name] = ROOT / name
    for pattern in ("main/java/io/hotspots/**/*.java", "test/java/io/hotspots/**/*.java",
                    "main/resources/db/migration/V*.sql", "main/resources/db/private/V*.sql"):
        for src in (ROOT / "service/src").glob(pattern):
            files[src.relative_to(ROOT).as_posix()] = src
    for name, src in files.items():
        if src.is_symlink() or not src.is_file():
            raise ValueError(f"打包文件异常 {name}")
        (work / name).parent.mkdir(exist_ok=True, parents=True)
        copyfile(src, work / name)
    run(["mvn", "-B", "-ntp", "-f", "service/pom.xml", "package"], cwd=work, check=True)
    run([sys.executable, "-B", "tools/verify_portable.py"], cwd=work, check=True)
    return sorted([*files, "service/target/hotspots.jar"])


def package():
    version = ET.parse(ROOT/"service/pom.xml").findtext("{*}version")
    destination = ROOT / "service/target" / f"hotspots-backend-{version}.zip"
    destination.parent.mkdir(exist_ok=True)
    with TemporaryDirectory(prefix="hotspots-dist-") as tmp:
        work = Path(tmp)
        paths = assemble(work)
        with ZipFile(destination, "w", compression=ZIP_DEFLATED) as archive:
            for path in paths:
                archive.write(work / path, arcname=f"hotspots-backend-{version}/{path}")
            manifest = "".join(f"{sha256((work/path).read_bytes()).hexdigest()}  {path}\n" for path in paths)
            archive.writestr(f"hotspots-backend-{version}/SHA256SUMS", manifest)
    print("已验证独立包", destination, sha256(destination.read_bytes()).hexdigest())


if __name__ == "__main__":
    package()
