#!/usr/bin/env python3
"""Strip duplicate classes from AMap 3dmap SDK."""
import os
import io
import zipfile

STRIP_PREFIXES = ["com/amap/api/location/", "com/amap/api/fence/"]

def main():
    script_dir = os.path.dirname(os.path.abspath(__file__))
    libs_dir = os.path.join(script_dir, "app", "libs")
    jniLibs_dir = os.path.join(script_dir, "app", "src", "main", "jniLibs")
    
    os.makedirs(libs_dir, exist_ok=True)
    os.makedirs(jniLibs_dir, exist_ok=True)
    
    aar_path = os.path.join(
        os.path.expanduser("~"),
        ".gradle", "caches", "modules-2", "files-2.1",
        "com.amap.api", "3dmap", "9.7.0",
        "b9a730cde4f21e249c8e04cfddf706c4a84e1f41",
        "3dmap-9.7.0.jar"
    )
    
    if not os.path.exists(aar_path):
        print(f"ERROR: AAR not found at {aar_path}")
        return
    
    print(f"Using AAR: {aar_path}")
    output_jar = os.path.join(libs_dir, "3dmap-stripped.jar")
    
    print("Stripping duplicate classes from 3dmap JAR...")
    stripped_count = 0
    kept_count = 0
    
    so_count = 0
    with zipfile.ZipFile(aar_path, 'r') as jar_in:
        with zipfile.ZipFile(output_jar, 'w', zipfile.ZIP_DEFLATED) as jar_out:
            for item in jar_in.namelist():
                if item.endswith('.so'):
                    # Extract .so files to jniLibs (strip 'lib/' prefix)
                    so_path = os.path.join(jniLibs_dir, item.replace('lib/', '', 1))
                    os.makedirs(os.path.dirname(so_path), exist_ok=True)
                    with open(so_path, 'wb') as f:
                        f.write(jar_in.read(item))
                    so_count += 1
                    continue
                should_strip = any(item.startswith(prefix) for prefix in STRIP_PREFIXES)
                if should_strip:
                    stripped_count += 1
                else:
                    jar_out.writestr(item, jar_in.read(item))
                    kept_count += 1

    print(f"Stripped {stripped_count} duplicate classes, kept {kept_count} entries")
    print(f"Extracted {so_count} native libraries to {jniLibs_dir}")
    print(f"Output: {output_jar}")
    print("Done!")

if __name__ == '__main__':
    main()