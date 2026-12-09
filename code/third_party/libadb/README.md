# Wireless ADB pairing JNI

Rebuild from `code/` on a macOS or Linux NDK host. Install the CMake and NDK revisions in the source lock. [Source lock](source.lock.json)

```sh
python3 third_party/libadb/build_android.py \
  --sdk "$ANDROID_HOME" \
  --ndk "$ANDROID_HOME/ndk/29.0.14206865" \
  --work /tmp/jiumi-libadb-build \
  --output /tmp/jiumi-libadb-candidate \
  --jobs 4
```

Use a fresh output directory and keep the build receipt. Repository checks match the packaged libraries and license files against the receipt's provenance summary. [Provenance](provenance.json)

The Shizuku pairing code's BoringSSL dependency resolves through its Android package to the Google BoringSSL submodule. [Shizuku dependency](https://github.com/RikkaApps/Shizuku/blob/2650830c5b099ae0dd34fedf614d4f592ca05d65/manager/build.gradle#L185) · [BoringSSL Android POM](https://repo.maven.apache.org/maven2/io/github/vvb2060/ndk/boringssl/20250114/boringssl-20250114.pom) · [Submodule tree](https://api.github.com/repos/vvb2060/BoringSSL_Android/git/trees/20b87e2e25a793531c9cd651c629c62976b42e2b?recursive=1)

For an update, validate pairing and shell reconnect on Android, including a 16 KB page-size device. Output hashes can vary across build hosts.
