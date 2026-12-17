# Shared settings for the Argosy Desktop VM test lab. Sourced by the other vmlab scripts.
# VMs are named argosy-lab-<profile>; nothing here touches any other domain.
LAB=${ARGOSY_LAB_DIR:-$(cat "$(dirname "${BASH_SOURCE[0]}")/lab-dir.local" 2>/dev/null)}
[ -n "$LAB" ] || { echo "set ARGOSY_LAB_DIR or write the lab folder to scripts/desktop/vmlab/lab-dir.local" >&2; exit 2; }
# Session libvirt: the VMs run as the owner (the drive is private to them) and stay apart from the
# system VMs. Guests use user-mode networking and reach the host, and the RomM testbed, at 10.0.2.2.
export LIBVIRT_DEFAULT_URI=qemu:///session
ROMM_FROM_GUEST=http://10.0.2.2:8093
lab_env="$(dirname "${BASH_SOURCE[0]}")/../../../lab.env"
[ -f "$lab_env" ] && . "$lab_env"
LAB_POOL=${LAB_POOL:-VMDisks}
[ "$LAB_POOL" != default ] || { echo "LAB_POOL=default: lab disks belong in the VMDisks pool" >&2; exit 2; }
PROFILES="fedora-gnome fedora-kde ubuntu-gnome"

lab_domain() {
    case "$1" in
        fedora-gnome|fedora-kde|ubuntu-gnome) echo "argosy-lab-$1" ;;
        *) echo "unknown profile '$1' (one of: $PROFILES)" >&2; exit 2 ;;
    esac
}

# The pool's folder, read from the system connection where the pool is defined.
lab_pool_dir() {
    virsh -c qemu:///system pool-dumpxml "$LAB_POOL" | sed -n 's:.*<path>\(.*\)</path>.*:\1:p'
}

lab_base_image() {
    case "$1" in
        fedora-*) echo "$(lab_pool_dir)/argosy-lab-base-fedora-44-cloud.qcow2" ;;
        ubuntu-*) echo "$(lab_pool_dir)/argosy-lab-base-ubuntu-26.04-cloud.qcow2" ;;
    esac
}
