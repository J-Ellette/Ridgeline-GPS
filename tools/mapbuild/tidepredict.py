"""The phone's tide maths (core/model Tides.kt) in Python, so tides.py can check each station against NOAA's own
predictions before it goes in the file (Session D01).

Ported, as Tides.kt is, from ryan-lang/tides (Go, MIT License, Copyright (c) 2023 Ryan Lang), after pytides and
Schureman's Manual of Harmonic Analysis and Prediction of Tides (1958). Keep the two in step.
"""
from __future__ import annotations

import datetime as dt
import math

FEET_PER_METER = 3.28084
_R = math.radians


def _mod(a: float) -> float:
    return ((a % 360) + 360) % 360


def _poly(c, x):
    r = 0.0
    for k in reversed(range(len(c))):
        r = r * x + c[k]
    return r


def _dpoly(c, x):
    if len(c) == 1:
        return 0.0
    r = 0.0
    for k in reversed(range(1, len(c))):
        r = r * x + k * c[k]
    return r


def _sexa(d, m, s):
    return d + m / 60 + s / 3600


SOLAR_PERIGEE = [280.46645 - 357.5291, 36000.76932 - 35999.0503, 0.0003032 + 0.0001559, 0.00000048]
SOLAR_LONGITUDE = [280.46645, 36000.76983, 0.0003032]
LUNAR_LONGITUDE = [218.3164591, 481267.88134236, -0.0013268, 1 / 538841.0 - 1 / 65194000.0]
LUNAR_NODE = [125.044555, -1934.1361849, 0.0020762, 1 / 467410.0, -1 / 60616000.0]
LUNAR_PERIGEE = [83.353243, 4069.0137111, -0.0103238, -1 / 80053.0, 1 / 18999000.0]
LUNAR_INCLINATION = 5.145
OBLIQUITY = [v * 1e-2 ** k for k, v in enumerate([
    _sexa(23, 26, 21.448), _sexa(0, 0, -4680.93), _sexa(0, 0, -1.55), _sexa(0, 0, 1999.25), _sexa(0, 0, -51.38),
    _sexa(0, 0, -249.67), _sexa(0, 0, -39.05), _sexa(0, 0, 7.12), _sexa(0, 0, 27.87), _sexa(0, 0, 5.79), _sexa(0, 0, 2.45)])]


class Astro:
    def __init__(self, t: dt.datetime):
        jd = t.timestamp() / 86400.0 + 2440587.5
        T = (jd - 2451545.0) / 36525

        def v(c):
            return _mod(_poly(c, T))

        def sp(c):
            return _dpoly(c, T) / (24 * 365.25 * 100)

        self.s, self.h, self.p, self.n, self.pp = v(LUNAR_LONGITUDE), v(SOLAR_LONGITUDE), v(LUNAR_PERIGEE), v(LUNAR_NODE), v(SOLAR_PERIGEE)
        self.omega, self.i = v(OBLIQUITY), LUNAR_INCLINATION
        hour = (jd - math.floor(jd)) * 360.0
        self.values = [hour + self.h - self.s, self.s, self.h, self.p, self.n, self.pp, 90.0]
        self.speeds = [15.0 + sp(SOLAR_LONGITUDE) - sp(LUNAR_LONGITUDE), sp(LUNAR_LONGITUDE), sp(SOLAR_LONGITUDE),
                       sp(LUNAR_PERIGEE), sp(LUNAR_NODE), sp(SOLAR_PERIGEE), 0.0]
        N, i, om = _R(self.n), _R(self.i), _R(self.omega)
        self.I = _mod(math.degrees(math.acos(math.cos(i) * math.cos(om) - math.sin(i) * math.sin(om) * math.cos(N))))
        e1 = math.atan(math.cos(0.5 * (om - i)) / math.cos(0.5 * (om + i)) * math.tan(0.5 * N)) - 0.5 * N
        e2 = math.atan(math.sin(0.5 * (om - i)) / math.sin(0.5 * (om + i)) * math.tan(0.5 * N)) - 0.5 * N
        self.xi = _mod(-(e1 + e2) * 180 / math.pi)
        self.nu = _mod((e1 - e2) * 180 / math.pi)
        I, nu = _R(self.I), _R(self.nu)
        self.nup = _mod(math.degrees(math.atan(math.sin(2 * I) * math.sin(nu) / (math.sin(2 * I) * math.cos(nu) + 0.3347))))
        self.nupp = _mod(math.degrees(0.5 * math.atan(math.sin(I) ** 2 * math.sin(2 * nu) / (math.sin(I) ** 2 * math.cos(2 * nu) + 0.0727))))
        self.P = self.p - self.xi


def _f_mm(a):
    om, i, I = _R(a.omega), _R(a.i), _R(a.I)
    return (2 / 3 - math.sin(I) ** 2) / ((2 / 3 - math.sin(om) ** 2) * (1 - 1.5 * math.sin(i) ** 2))


def _f_mf(a):
    om, i, I = _R(a.omega), _R(a.i), _R(a.I)
    return math.sin(I) ** 2 / (math.sin(om) ** 2 * math.cos(0.5 * i) ** 4)


def _f_o1(a):
    om, i, I = _R(a.omega), _R(a.i), _R(a.I)
    return math.sin(I) * math.cos(0.5 * I) ** 2 / (math.sin(om) * math.cos(0.5 * om) ** 2 * math.cos(0.5 * i) ** 4)


def _f_j1(a):
    om, i, I = _R(a.omega), _R(a.i), _R(a.I)
    return math.sin(2 * I) / (math.sin(2 * om) * (1 - 1.5 * math.sin(i) ** 2))


def _f_oo1(a):
    om, i, I = _R(a.omega), _R(a.i), _R(a.I)
    return math.sin(I) * math.sin(0.5 * I) ** 2 / (math.sin(om) * math.sin(0.5 * om) ** 2 * math.cos(0.5 * i) ** 4)


def _f_m2(a):
    om, i, I = _R(a.omega), _R(a.i), _R(a.I)
    return math.cos(0.5 * I) ** 4 / (math.cos(0.5 * om) ** 4 * math.cos(0.5 * i) ** 4)


def _f_k1(a):
    om, i, I, nu = _R(a.omega), _R(a.i), _R(a.I), _R(a.nu)
    mean = 0.5023 * math.sin(2 * om) * (1 - 1.5 * math.sin(i) ** 2) + 0.1681
    return math.sqrt(0.2523 * math.sin(2 * I) ** 2 + 0.1689 * math.sin(2 * I) * math.cos(nu) + 0.0283) / mean


def _f_l2(a):
    P, I = _R(a.P), _R(a.I)
    return _f_m2(a) * math.sqrt(1 - 12 * math.tan(0.5 * I) ** 2 * math.cos(2 * P) + 36 * math.tan(0.5 * I) ** 4)


def _f_k2(a):
    om, i, I, nu = _R(a.omega), _R(a.i), _R(a.I), _R(a.nu)
    mean = 0.5023 * math.sin(om) ** 2 * (1 - 1.5 * math.sin(i) ** 2) + 0.0365
    return math.sqrt(0.2523 * math.sin(I) ** 4 + 0.0367 * math.sin(I) ** 2 * math.cos(2 * nu) + 0.0013) / mean


def _f_m1(a):
    P, I = _R(a.P), _R(a.I)
    return _f_o1(a) * math.sqrt(0.25 + 1.5 * math.cos(I) * math.cos(2 * P) * math.cos(0.5 * I) ** -0.5
                                + 2.25 * math.cos(I) ** 2 * math.cos(0.5 * I) ** -4)


def _u_l2(a):
    I, P = _R(a.I), _R(a.P)
    r = math.degrees(math.atan(math.sin(2 * P) / ((1 / 6) * math.tan(0.5 * I) ** -2 - math.cos(2 * P))))
    return 2 * a.xi - 2 * a.nu - r


def _u_m1(a):
    I, P = _R(a.I), _R(a.P)
    q = math.degrees(math.atan((5 * math.cos(I) - 1) / (7 * math.cos(I) + 1) * math.tan(P)))
    return a.xi - a.nu + q


def _one(a):
    return 1.0


def _zero(a):
    return 0.0


def _u_m2(a):
    return 2 * a.xi - 2 * a.nu


def _u_o1(a):
    return 2 * a.xi - a.nu


# name: (Doodson coefficients, u, f)
BASIC = {
    "SA": ([0, 0, 1, 0, 0, 0, 0], _zero, _one), "SSA": ([0, 0, 2, 0, 0, 0, 0], _zero, _one),
    "MM": ([0, 1, 0, -1, 0, 0, 0], _zero, _f_mm), "MF": ([0, 2, 0, 0, 0, 0, 0], lambda a: -2 * a.xi, _f_mf),
    "Q1": ([1, -2, 0, 1, 0, 0, 1], _u_o1, _f_o1), "O1": ([1, -1, 0, 0, 0, 0, 1], _u_o1, _f_o1),
    "K1": ([1, 1, 0, 0, 0, 0, -1], lambda a: -a.nup, _f_k1), "J1": ([1, 2, 0, -1, 0, 0, -1], lambda a: -a.nu, _f_j1),
    "M1": ([1, 0, 0, 0, 0, 0, 1], _u_m1, _f_m1), "P1": ([1, 1, -2, 0, 0, 0, 1], _zero, _one),
    "S1": ([1, 1, -1, 0, 0, 0, 0], _zero, _one), "OO1": ([1, 3, 0, 0, 0, 0, -1], lambda a: -2 * a.xi - a.nu, _f_oo1),
    "2N2": ([2, -2, 0, 2, 0, 0, 0], _u_m2, _f_m2), "N2": ([2, -1, 0, 1, 0, 0, 0], _u_m2, _f_m2),
    "NU2": ([2, -1, 2, -1, 0, 0, 0], _u_m2, _f_m2), "M2": ([2, 0, 0, 0, 0, 0, 0], _u_m2, _f_m2),
    "LAM2": ([2, 1, -2, 1, 0, 0, 2], _u_m2, _f_m2), "L2": ([2, 1, 0, -1, 0, 0, 2], _u_l2, _f_l2),
    "T2": ([2, 2, -3, 0, 0, 1, 0], _zero, _one), "S2": ([2, 2, -2, 0, 0, 0, 0], _zero, _one),
    "R2": ([2, 2, -1, 0, 0, -1, 2], _zero, _one), "K2": ([2, 2, 0, 0, 0, 0, 0], lambda a: -2 * a.nupp, _f_k2),
    "M3": ([3, 0, 0, 0, 0, 0, 0], lambda a: 1.5 * _u_m2(a), lambda a: _f_m2(a) ** 1.5),
}
COMPOUND = {
    "MSF": [("S2", 1), ("M2", -1)], "2Q1": [("N2", 1), ("J1", -1)], "RHO": [("NU2", 1), ("K1", -1)],
    "MU2": [("M2", 2), ("S2", -1)], "2SM2": [("S2", 2), ("M2", -1)], "2MK3": [("M2", 1), ("O1", 1)],
    "MK3": [("M2", 1), ("K1", 1)], "MN4": [("M2", 1), ("N2", 1)], "M4": [("M2", 2)], "MS4": [("M2", 1), ("S2", 1)],
    "S4": [("S2", 2)], "M6": [("M2", 3)], "S6": [("S2", 3)], "M8": [("M2", 4)],
}


def _parts(name, a):
    """(V, speed, u, f) of a constituent at [a]."""
    if name in BASIC:
        c, u, f = BASIC[name]
        return (sum(x * y for x, y in zip(c, a.values)), sum(x * y for x, y in zip(c, a.speeds)), u(a), f(a))
    v = s = u = 0.0
    f = 1.0
    for m, k in COMPOUND[name]:
        mv, ms, mu, mf = _parts(m, a)
        v, s, u, f = v + mv * k, s + ms * k, u + mu * k, f * mf ** abs(k)
    return v, s, u, f


class Curve:
    """A reference station's tide (metres above MLLW) from [start]: z0, and (name, amplitude m, phase °) triples."""

    def __init__(self, z0: float, constituents, start: dt.datetime):
        a = Astro(start)
        self.start, self.z0 = start, z0
        self.terms = []
        for name, amp, phase in constituents:
            if amp == 0 or (name not in BASIC and name not in COMPOUND):
                continue
            v, s, u, f = _parts(name, a)
            self.terms.append((amp * f, math.radians(s), math.radians(v + _mod(u) - phase)))

    def at(self, hours: float) -> float:
        return self.z0 + sum(A * math.cos(w * hours + p) for A, w, p in self.terms)

    def slope(self, hours: float) -> float:
        return -sum(A * w * math.sin(w * hours + p) for A, w, p in self.terms)

    def extremes(self, hours: float):
        """[(datetime, metres, is_high)] over [hours] from the start."""
        out, x, s, step = [], 0.0, self.slope(0.0), 0.1
        while x < hours:
            nx = min(x + step, hours)
            ns = self.slope(nx)
            if (s > 0 >= ns) or (s < 0 <= ns):
                lo, hi, rising = x, nx, s > 0
                while hi - lo > 1 / 3600:
                    m = (lo + hi) / 2
                    if (self.slope(m) > 0) == rising:
                        lo = m
                    else:
                        hi = m
                t = (lo + hi) / 2
                out.append((self.start + dt.timedelta(hours=t), self.at(t), rising))
            x, s = nx, ns
        return out
