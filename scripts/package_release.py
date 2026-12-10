"""Create a self-contained source + runnable JAR release, excluding local tools, secrets and database data."""
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED

root=Path(__file__).resolve().parents[1]
release=root/'dist'/'JRedis-1.0.0.zip'
release.parent.mkdir(exist_ok=True)
excluded={'.tools','data','out','.git','.idea','.vscode','dist','.agents','.codex','.aws','__pycache__','node_modules','.vercel','vercel-public'}
with ZipFile(release,'w',ZIP_DEFLATED) as archive:
    for file in root.rglob('*'):
        if not file.is_file():continue
        rel=file.relative_to(root)
        if any(part in excluded for part in rel.parts):continue
        if any(part.startswith('data-') for part in rel.parts):continue
        if file.name.startswith('.env') and file.name!='.env.example':continue
        if 'target' in rel.parts and (file.suffix!='.jar' or file.name.startswith('original-')):continue
        if file.suffix in {'.zip','.log','.pid'}:continue
        archive.write(file,Path('JRedis')/rel)
print(release)
