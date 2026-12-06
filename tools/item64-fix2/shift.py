import sys
import numpy as np
from PIL import Image

def load(p, box=None):
    im = Image.open(p).convert('L')
    a = np.asarray(im, dtype=np.float64)
    if box:
        x0,y0,x1,y1 = box
        a = a[y0:y1, x0:x1]
    return a

def phase_shift(a, b):
    # a -> b : find (dy,dx) such that b(y,x) ~ a(y-dy, x-dx)
    h, w = a.shape
    win = np.outer(np.hanning(h), np.hanning(w))
    A = np.fft.fft2((a - a.mean()) * win)
    B = np.fft.fft2((b - b.mean()) * win)
    R = A * np.conj(B)
    R /= np.maximum(np.abs(R), 1e-9)
    r = np.fft.ifft2(R).real
    idx = np.unravel_index(np.argmax(r), r.shape)
    dy, dx = idx
    if dy > h//2: dy -= h
    if dx > w//2: dx -= w
    peak = r[idx]
    return dx, dy, peak

if __name__ == '__main__':
    p1, p2 = sys.argv[1], sys.argv[2]
    box = None
    if len(sys.argv) >= 6:
        box = tuple(int(v) for v in sys.argv[3:7])
    a, b = load(p1, box), load(p2, box)
    if a.shape != b.shape:
        h = min(a.shape[0], b.shape[0]); w = min(a.shape[1], b.shape[1])
        a, b = a[:h,:w], b[:h,:w]
    dx, dy, peak = phase_shift(a, b)
    print(f"size={a.shape[1]}x{a.shape[0]} shift dx={dx} dy={dy} peak={peak:.4f}")
