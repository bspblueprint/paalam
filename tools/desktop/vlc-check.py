# Uses VLC's own UPnP discovery and player, as the Fire Stick app does.
import ctypes, sys, time, vlc
inst = vlc.Instance('--no-video-title-show', '--vout=dummy', '--aout=dummy', '--quiet')
disc = inst.media_discoverer_new('upnp'); disc.start()
def items(ml):
    ml.lock(); out = [ml.item_at_index(i) for i in range(ml.count())]; ml.unlock(); return out
server = None
for _ in range(60):
    time.sleep(0.5)
    found = [m for m in items(disc.media_list()) if m.get_meta(vlc.Meta.Title) == 'Paalam test']
    if found: server = found[0]; break
if not server: sys.exit('VLC did not find the server')
print('VLC found:', server.get_meta(vlc.Meta.Title))
def browse(m):
    m.parse_with_options(vlc.MediaParseFlag.network, 10000)
    for _ in range(100):
        time.sleep(0.1)
        if m.get_parsed_status() == vlc.MediaParsedStatus.done: break
    return items(m.subitems())
folders = browse(server); print('top:', [f.get_meta(vlc.Meta.Title) for f in folders])
files = browse(folders[0]); print('inside:', [(f.get_meta(vlc.Meta.Title), f.get_mrl()) for f in files])
p = inst.media_player_new(); p.set_media(files[0]); p.play()
for _ in range(100):
    time.sleep(0.1)
    if p.get_time() > 1000: break
print('state', p.get_state(), 'position ms', p.get_time(), 'length ms', p.get_length(), 'size', p.video_get_size())
p.set_time(3500); time.sleep(0.6); print('after seek: position ms', p.get_time(), p.get_state())
p.stop()
