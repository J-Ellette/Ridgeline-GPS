export const PACES = { relaxed: { label: "Relaxed", speed: 3.2 }, average: { label: "Average", speed: 4 }, brisk: { label: "Brisk", speed: 4.8 } };
export const PACE_KEY = "ridgeline-planner-pace";
export const GRADE_WINDOW = 100;

export function hikingPace(value) { return Object.hasOwn(PACES, value) ? value : "average"; }

export function speedKmh(grade, pace) {
  return PACES[hikingPace(pace)].speed * Math.exp(-3.5 * Math.abs(grade + 0.05)) / Math.exp(-3.5 * 0.05);
}

/** Android RouteStats: a centred 100 m grade for each segment, with shorter windows at the ends. */
export function profileGrades(points) {
  if (points.length < 2) return [];
  const grades = [];
  let lo = 0, hi = 0;
  for (let i = 0; i < points.length - 1; i++) {
    const mid = (points[i].at + points[i + 1].at) / 2;
    while (lo < i && points[lo + 1].at <= mid - GRADE_WINDOW / 2) lo++;
    if (hi < i + 1) hi = i + 1;
    while (hi < points.length - 1 && points[hi].at < mid + GRADE_WINDOW / 2) hi++;
    const run = points[hi].at - points[lo].at;
    grades.push(run > 0 ? (points[hi].ele - points[lo].ele) / run : 0);
  }
  return grades;
}

const flat = (meters, pace) => meters / 1000 / PACES[hikingPace(pace)].speed * 3600;

/** Returns whole seconds, like Android. Missing terrain spans use flat-ground time, never zero. */
export function movingTime(length, pace = "average", profile = null) {
  if (!Number.isFinite(length) || length <= 0) return 0;
  if (!profile?.points || profile.points.length < 2) return Math.floor(flat(length, pace));
  const points = profile.points, grades = profileGrades(points);
  const spacing = profile.spacing ?? (points.at(-1).at - points[0].at) / (points.length - 1);
  let seconds = flat(Math.max(0, points[0].at) + Math.max(0, length - points.at(-1).at), pace);
  for (let i = 1; i < points.length; i++) {
    const run = points[i].at - points[i - 1].at;
    if (run <= 0) continue;
    seconds += profile.missing && run > spacing * 1.5 ? flat(run, pace) : run / 1000 / speedKmh(grades[i - 1], pace) * 3600;
  }
  return Math.floor(seconds);
}

export function formatMovingTime(seconds) {
  if (seconds < 60) return "< 1 min";
  const minutes = Math.floor(seconds / 60);
  return minutes < 60 ? `${minutes} min` : `${Math.floor(minutes / 60)} h ${String(minutes % 60).padStart(2, "0")} min`;
}
