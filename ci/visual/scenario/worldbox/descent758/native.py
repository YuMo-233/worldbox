"""仅在独立合成局取得 human 后投递。窗口句柄来自当前 JVM 的 GLFW。"""
import ctypes as ct
import sys

from route import require


class Native:
    def __init__(self, handle):
        require(handle > 0, "没有原生窗口")
        self.window = ct.c_void_p(handle)
        if sys.platform == "win32":
            self.user = ct.windll.user32
            self.user.GetForegroundWindow.restype = ct.c_void_p
            self.backend = "WM_MOUSEWHEEL"
            return
        require(sys.platform == "linux", "只支持 X11 与 Windows")
        self.backend = "XTest"
        self.x = ct.CDLL("libX11.so.6")
        self.test = ct.CDLL("libXtst.so.6")
        self.x.XOpenDisplay.restype = ct.c_void_p
        self.display = ct.c_void_p(self.x.XOpenDisplay(None))
        require(self.display.value, "Xvfb 未就绪")
        self.x.XSetInputFocus(self.display, self.window, 2, 0)
        self.x.XSync(self.display, 0)

    def focus(self):
        if self.backend == "WM_MOUSEWHEEL":
            require(self.user.GetForegroundWindow() == self.window.value, "本机请保持合成局前台")
        else:
            focus, revert = ct.c_ulong(), ct.c_int()
            self.x.XGetInputFocus(self.display, ct.byref(focus), ct.byref(revert))
            require(focus.value == self.window.value, "X11 失焦")

    def look_down(self):
        self.focus()
        if self.backend == "WM_MOUSEWHEEL":
            self.user.mouse_event(1, 0, 240, 0, 0)
        else:
            require(self.test.XTestFakeRelativeMotionEvent(self.display, 0, 240, 0), "XTest 相对移动失败")
            self.x.XSync(self.display, 0)

    def wheel(self, delta):
        self.focus()
        if self.backend == "WM_MOUSEWHEEL":
            require(self.user.PostMessageW(self.window, 0x020A, (120 * delta) << 16, 0), "窗口拒收滚轮")
        else:
            for down in (1, 0):
                ok = self.test.XTestFakeButtonEvent(self.display, 4 if delta > 0 else 5, down, 0)
                require(ok, "XTest 滚轮投递失败")
            self.x.XSync(self.display, 0)
