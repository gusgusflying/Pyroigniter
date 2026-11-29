# A fake box on a serial pty: chatty status lines like the real one, and the real
# mailbox code (the stash-box harness) answering STASH commands.
import os, sys, subprocess, select, time
pty = sys.argv[1]; exe = sys.argv[2]
fd = os.open(pty, os.O_RDWR | os.O_NOCTTY)
h = subprocess.Popen([exe], stdin=subprocess.PIPE, stdout=subprocess.PIPE, bufsize=0)
buf = b''; last = 0; t0 = time.time()
while time.time() - t0 < 60:
    if time.time() - last > 0.5:
        os.write(fd, b'{"t":"status","state":"SAFE","key":0,"ch":8}\n'); last = time.time()
    r, _, _ = select.select([fd, h.stdout], [], [], 0.05)
    if fd in r:
        buf += os.read(fd, 4096)
        while b'\n' in buf:
            line, buf = buf.split(b'\n', 1)
            h.stdin.write(b'USB ' + line.strip(b'\r') + b'\n'); h.stdin.flush()
    if h.stdout in r:
        l = h.stdout.readline()
        if l.startswith(b'USB '): os.write(fd, l[4:])
