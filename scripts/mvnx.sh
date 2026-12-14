#!/bin/sh
# Maven 包装脚本。
#
# 为什么需要它：本机在 git-bash 里直接跑 mvn / mvnw 会报
#   ClassNotFoundException: org.codehaus.plexus.classworlds.launcher.Launcher
# 原因是 bin/mvn 那层 shell 在 MSYS 路径下算错了 MAVEN_HOME。这里跳过启动脚本，
# 直接 java -cp <classworlds> 调 launcher，Windows / git-bash / CI 都能用。
#
# 用法与 mvn 完全一致：sh scripts/mvnx.sh -o -B -DexcludedGroups=integration test
set -e

repo_root=$(git rev-parse --show-toplevel 2>/dev/null || pwd)
# git-bash 给出的可能是 /d/Java-Project/... 这种 MSYS 路径，native JVM 不认，
# 必须转成 D:/Java-Project/... ；否则 surefire 的 fork 里测试类加载不到。
if command -v cygpath >/dev/null 2>&1; then
    repo_root=$(cygpath -m "$repo_root")
fi

for home in "${MAVEN_HOME:-}" /d/develop/apache-maven-3.9.11 /d/develop/apache-maven-3.9.4 \
            /usr/share/maven /opt/maven; do
    [ -n "$home" ] || continue
    for jar in "$home"/boot/plexus-classworlds-*.jar; do
        [ -f "$jar" ] || continue
        exec java -cp "$jar" \
            -Dclassworlds.conf="$home/bin/m2.conf" \
            -Dmaven.home="$home" \
            -Dmaven.multiModuleProjectDirectory="$repo_root" \
            org.codehaus.plexus.classworlds.launcher.Launcher "$@"
    done
done

# 退回 PATH 上的 mvn（Linux / macOS / GitHub runner 走这条，不需要上面的绕行）
if command -v mvn >/dev/null 2>&1 && [ "$(cd "$repo_root" && mvn -v 2>&1 | head -1)" != "" ]; then
    exec mvn "$@"
fi

echo "scripts/mvnx.sh: 找不到可用的 Maven（试过 \$MAVEN_HOME、/d/develop/apache-maven-*、PATH）" >&2
exit 127
