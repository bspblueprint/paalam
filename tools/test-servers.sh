#!/bin/bash
# Turns a throwaway Ubuntu machine into a small NAS: one folder over SMB, NFS and SFTP. Only for automatic tests.
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive
apt-get update -qq
apt-get install -y -qq samba nfs-kernel-server openssh-server > /dev/null

id tester > /dev/null 2>&1 || useradd -m -u 1500 -s /bin/bash tester
echo 'tester:nas-secret' | chpasswd
mkdir -p /srv/nas/films /srv/open
echo "from the nas" > "/srv/nas/hello nas.txt"
head -c 3000000 /dev/urandom > /srv/nas/films/clip.bin
echo "for everyone" > /srv/open/guest.txt
chown -R tester:tester /srv/nas
chmod 755 /srv/nas; chmod 777 /srv/open

cat > /etc/samba/smb.conf <<'C'
[global]
  server min protocol = SMB2
  map to guest = Bad User
  security = user
[media]
  path = /srv/nas
  valid users = tester
  read only = no
[open]
  path = /srv/open
  guest ok = yes
  read only = yes
C
printf 'nas-secret\nnas-secret\n' | smbpasswd -s -a tester
systemctl restart smbd

echo '/srv/nas *(rw,insecure,no_subtree_check,all_squash,anonuid=1500,anongid=1500)' > /etc/exports
systemctl restart nfs-kernel-server
exportfs -ra

mkdir -p /run/sshd /etc/ssh/sshd_config.d
echo 'PasswordAuthentication yes' > /etc/ssh/sshd_config.d/00-tests.conf
mkdir -p /home/tester/.ssh
[ -f /tmp/paalam-key ] || ssh-keygen -q -t ed25519 -N 'key-secret' -f /tmp/paalam-key
cp /tmp/paalam-key.pub /home/tester/.ssh/authorized_keys
chown -R tester:tester /home/tester/.ssh; chmod 700 /home/tester/.ssh; chmod 755 /home/tester; chmod 644 /tmp/paalam-key
systemctl restart ssh
echo "test servers are up"
