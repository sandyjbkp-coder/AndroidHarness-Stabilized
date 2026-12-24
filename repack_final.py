#!/data/local/tmp/androidharness/com.androidharness.app.ci.debug/linux/bin/python3
import zipfile
from zipfile import ZipInfo

jar = "/data/local/tmp/androidharness/com.androidharness.app.ci.debug/linux/gradle-home/caches/modules-2/files-2.1/com.android.tools.build/aapt2/9.3.1-15703166/5287feac13566b9165cdf02c77565e68aec3aad0/aapt2-9.3.1-15703166-linux.jar"

with open("/tmp/aapt2jar_real/aapt2", "rb") as f:
    data = f.read()

print("aapt2 starts:", data[:4].hex())

with zipfile.ZipFile(jar, "w", zipfile.ZIP_DEFLATED) as z:
    for n, d in [("META-INF/MANIFEST.MF", b"Manifest-Version: 1.0\n\n"),
                 ("NOTICE", b"Android Asset Packaging Tool\n")]:
        zi = ZipInfo(n, date_time=(1980, 2, 1, 0, 0, 0))
        zi.compress_type = zipfile.ZIP_DEFLATED
        z.writestr(zi, d)
    zi = ZipInfo("aapt2", date_time=(1980, 2, 1, 0, 0, 0))
    zi.compress_type = zipfile.ZIP_DEFLATED
    z.writestr(zi, data)

print("jar repacked with real ELF")
