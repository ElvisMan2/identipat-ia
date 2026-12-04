"""Manual, synthetic, bounded F2 audit; never used by CI."""
import gc
import resource
from io import BytesIO
from pathlib import Path
from time import perf_counter, process_time

from PIL import Image

from preprocessing_service.core.config import Settings
from preprocessing_service.services.image_normalizer import ImageNormalizationError, normalize_image


def metric(path: str) -> str:
    file = Path(path)
    return file.read_text().strip() if file.exists() else "unavailable"


print("memory.current.before", metric("/sys/fs/cgroup/memory.current"))
print("cpu.stat.before", metric("/sys/fs/cgroup/cpu.stat").replace("\n", ";"))
settings = Settings()
for label, size, format in [
    ("jpeg-representative", (2048, 1536), "JPEG"),
    ("png-representative", (2048, 1536), "PNG"),
    ("png-near-limit", (5000, 4000), "PNG"),
]:
    image = Image.new("RGB", size, (30, 80, 120))
    source = BytesIO()
    image.save(source, format)
    payload = source.getvalue()
    mime = "image/jpeg" if format == "JPEG" else "image/png"
    started_wall, started_cpu = perf_counter(), process_time()
    try:
        output, _, width, height = normalize_image(payload, mime, settings)
        status = "OK"
        output_size = len(output)
    except ImageNormalizationError as exc:
        status = exc.code
        output_size = 0
        width, height = size
    print(label, "dimensions", f"{width}x{height}", "input_bytes", len(payload),
          "output_bytes", output_size, "status", status,
          "wall_seconds", round(perf_counter() - started_wall, 3),
          "process_cpu_seconds", round(process_time() - started_cpu, 3))
    del image, source, payload
    if status == "OK":
        del output
    gc.collect()

# A compressed 16 MP JPEG that expands above the 5 MiB output limit.
image = Image.merge("RGB", [Image.effect_noise((4000, 4000), 100) for _ in range(3)])
source = BytesIO()
image.save(source, "JPEG", quality=8)
payload = source.getvalue()
del image, source
gc.collect()
started_wall, started_cpu = perf_counter(), process_time()
try:
    output, _, _, _ = normalize_image(payload, "image/jpeg", settings)
    status = "OK"
    output_size = len(output)
except ImageNormalizationError as exc:
    status = exc.code
    output_size = 0
print("jpeg-expanding", "dimensions", "4000x4000", "input_bytes", len(payload),
      "output_bytes", output_size, "status", status,
      "wall_seconds", round(perf_counter() - started_wall, 3),
      "process_cpu_seconds", round(process_time() - started_cpu, 3))
small = BytesIO()
Image.new("RGB", (64, 64), (1, 2, 3)).save(small, "PNG")
for label, payload in [("invalid", b"\x89PNG\r\n\x1a\ncorrupt"),
                       ("valid", small.getvalue())]:
    for _ in range(3):
        try:
            normalize_image(payload, "image/png", settings)
            status = "OK"
        except ImageNormalizationError as exc:
            status = exc.code
    print(label, "iterations", 3, "last_status", status)
print("memory.current.after", metric("/sys/fs/cgroup/memory.current"))
print("memory.peak", metric("/sys/fs/cgroup/memory.peak"))
print("process.maxrss_kib", resource.getrusage(resource.RUSAGE_SELF).ru_maxrss)
print("cpu.stat.after", metric("/sys/fs/cgroup/cpu.stat").replace("\n", ";"))
