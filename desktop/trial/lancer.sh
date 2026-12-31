#!/bin/sh
# Essai des moteurs vidéo de QorveL sur ce PC. Sans argument, les quatre l'un après l'autre ; sinon ceux nommés :
# mpv-image mpv-fenetre vlc-image vlc-fenetre
cd "$(dirname "$0")" || exit 1
java=java
[ -n "$JAVA_HOME" ] && java="$JAVA_HOME/bin/java"
version=$("$java" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -n 1)
if [ -z "$version" ] || [ "$version" -lt 21 ]; then
    echo "Il faut Java 21 ou plus, avec affichage (paquet sans « headless ») : voir LISEZMOI.txt." >&2
    exit 1
fi
if [ "$(uname -m)" != x86_64 ]; then
    echo "Cet essai ne tourne que sur un PC x86_64." >&2
    exit 1
fi
# The window of Java is an X11 one, XWayland's in a Wayland session: the engines are to draw there too.
unset WAYLAND_DISPLAY
ulimit -c 0
# Otherwise the C library keeps, for each of the many threads, what the streams gone by took.
export MALLOC_ARENA_MAX=2
# The program that serves the streams is the one measured: what it no longer uses would count as memory of the engine.
memory="-Xmx200m -XX:+UseSerialGC"
report=resultats-moteurs.txt
[ "$version" -ge 24 ] && native=--enable-native-access=ALL-UNNAMED
run() {
    # shellcheck disable=SC2086
    "$java" $memory $native -Dfile.encoding=UTF-8 -cp "lib/*" io.github.zimbrel.qorvel.desktop.trial.MainKt "$1" "$report" flux >/dev/null 2>&1
    code=$?
    if [ $code -ne 0 ]; then
        echo "$1 : arrêté avec le code $code" | tee -a "$report"
    fi
}
rm -f "$report"
run machine
[ $# -eq 0 ] && set -- mpv-image mpv-fenetre vlc-image vlc-fenetre
for mode in "$@"; do
    echo "Essai de $mode…"
    run "$mode"
done
# Left by a crash of the JVM; it names folders of the user.
rm -f hs_err_pid*.log
echo "Terminé. Fichier à renvoyer : $report"
