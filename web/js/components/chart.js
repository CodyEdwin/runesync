// Dependency-free SVG line/area chart used by the Bank value history and XP
// tracker. Returns an <svg> element; colors inherit the RuneProgress palette.

const NS = "http://www.w3.org/2000/svg";

function svgEl(tag, attrs = {}) {
  const el = document.createElementNS(NS, tag);
  for (const [key, value] of Object.entries(attrs)) {
    if (value !== null && value !== undefined) el.setAttribute(key, String(value));
  }
  return el;
}

function smoothPath(coords) {
  if (coords.length === 0) return "";
  if (coords.length === 1) return `M ${coords[0].x} ${coords[0].y}`;
  let d = `M ${coords[0].x.toFixed(2)} ${coords[0].y.toFixed(2)}`;
  for (let i = 0; i < coords.length - 1; i++) {
    const p0 = coords[i];
    const p1 = coords[i + 1];
    const midX = (p0.x + p1.x) / 2;
    d += ` C ${midX.toFixed(2)} ${p0.y.toFixed(2)}, ${midX.toFixed(2)} ${p1.y.toFixed(2)}, ${p1.x.toFixed(2)} ${p1.y.toFixed(2)}`;
  }
  return d;
}

function shortDate(value) {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return "";
  return date.toLocaleDateString("en-GB", { day: "numeric", month: "short" });
}

/**
 * @param {Array<{at: string, value: number}>} rawPoints
 * @param {{width?: number, height?: number, valueFormatter?: (n:number)=>string, color?: string, id?: string, ariaLabel?: string}} opts
 */
export function lineChart(rawPoints, opts = {}) {
  const width = opts.width || 360;
  const height = opts.height || 170;
  const valueKey = opts.valueKey || "value";
  const valueFormatter = opts.valueFormatter || ((n) => String(Math.round(n)));
  const color = opts.color || "#ffb347";
  const colorSoft = opts.colorSoft || "#ff981f";
  const pad = { left: 10, right: 10, top: 22, bottom: 24 };
  const chartW = width - pad.left - pad.right;
  const chartH = height - pad.top - pad.bottom;
  const points = (rawPoints || []).filter((p) => p && Number.isFinite(Number(p[valueKey])));
  const gradientId = `chart-grad-${String(opts.id || "default").replace(/[^A-Za-z0-9_-]/g, "")}`;

  const svg = svgEl("svg", {
    viewBox: `0 0 ${width} ${height}`,
    width: "100%",
    preserveAspectRatio: "none",
    role: "img",
    "aria-label": opts.ariaLabel || "History chart",
    class: "line-chart",
  });

  const defs = svgEl("defs");
  const gradient = svgEl("linearGradient", { id: gradientId, x1: "0", y1: "0", x2: "0", y2: "1" });
  gradient.append(
    svgEl("stop", { offset: "0%", "stop-color": colorSoft, "stop-opacity": "0.38" }),
    svgEl("stop", { offset: "65%", "stop-color": colorSoft, "stop-opacity": "0.10" }),
    svgEl("stop", { offset: "100%", "stop-color": colorSoft, "stop-opacity": "0" }),
  );
  defs.append(gradient);
  svg.append(defs);

  if (points.length === 0) {
    const empty = svgEl("text", { x: width / 2, y: height / 2, "text-anchor": "middle", fill: "#8d8479", "font-size": "12", "font-family": "InterLocal, sans-serif" });
    empty.textContent = "No history yet";
    svg.append(empty);
    return svg;
  }

  const values = points.map((p) => Number(p[valueKey]));
  let minV = Math.min(...values);
  let maxV = Math.max(...values);
  if (minV === maxV) {
    const padV = Math.max(1, Math.abs(maxV) * 0.05);
    minV -= padV;
    maxV += padV;
  } else {
    const padV = (maxV - minV) * 0.08;
    minV -= padV;
    maxV += padV;
  }
  const times = points.map((p) => (p.at ? new Date(p.at).getTime() : NaN));
  const useTime = times.every((t) => Number.isFinite(t)) && Math.max(...times) > Math.min(...times);
  const minT = useTime ? Math.min(...times) : 0;
  const maxT = useTime ? Math.max(...times) : points.length - 1;

  const coords = points.map((p, index) => {
    const ratio = points.length === 1 ? 0.5 : useTime ? (times[index] - minT) / (maxT - minT) : index / (points.length - 1);
    const x = pad.left + ratio * chartW;
    const y = pad.top + (1 - (Number(p[valueKey]) - minV) / (maxV - minV)) * chartH;
    return { x, y, point: p };
  });

  // Horizontal grid lines.
  for (const fraction of [0, 0.5, 1]) {
    const y = pad.top + fraction * chartH;
    svg.append(
      svgEl("line", {
        x1: pad.left,
        x2: width - pad.right,
        y1: y,
        y2: y,
        stroke: "#ffffff",
        "stroke-opacity": "0.07",
        "stroke-width": "1",
        "stroke-dasharray": fraction === 1 ? "none" : "3 5",
      }),
    );
  }

  const linePath = smoothPath(coords);
  if (coords.length > 1) {
    const areaPath = `${linePath} L ${coords[coords.length - 1].x.toFixed(2)} ${(pad.top + chartH).toFixed(2)} L ${coords[0].x.toFixed(2)} ${(pad.top + chartH).toFixed(2)} Z`;
    svg.append(svgEl("path", { d: areaPath, fill: `url(#${gradientId})`, stroke: "none" }));
  }
  svg.append(svgEl("path", { d: linePath, fill: "none", stroke: color, "stroke-width": "2.4", "stroke-linecap": "round", "stroke-linejoin": "round", "vector-effect": "non-scaling-stroke" }));

  const last = coords[coords.length - 1];
  const first = coords[0];
  svg.append(svgEl("circle", { cx: first.x, cy: first.y, r: "3", fill: "#17130f", stroke: color, "stroke-width": "1.8" }));
  svg.append(svgEl("circle", { cx: last.x, cy: last.y, r: "8", fill: color, "fill-opacity": "0.18" }));
  svg.append(svgEl("circle", { cx: last.x, cy: last.y, r: "3.6", fill: color, stroke: "#17130f", "stroke-width": "1.5" }));

  // Peak value label and date labels.
  const maxLabel = svgEl("text", { x: pad.left, y: 13, fill: "#d8cdbd", "font-size": "10.5", "font-weight": "600", "font-family": "InterLocal, sans-serif" });
  maxLabel.textContent = `Peak ${valueFormatter(Math.max(...values))}`;
  svg.append(maxLabel);
  if (points.length > 1) {
    const startLabel = svgEl("text", { x: pad.left, y: height - 6, fill: "#8d8479", "font-size": "10", "font-family": "InterLocal, sans-serif" });
    startLabel.textContent = shortDate(points[0].at);
    const endLabel = svgEl("text", { x: width - pad.right, y: height - 6, "text-anchor": "end", fill: "#8d8479", "font-size": "10", "font-family": "InterLocal, sans-serif" });
    endLabel.textContent = shortDate(points[points.length - 1].at);
    svg.append(startLabel, endLabel);
  }

  // Invisible hover targets with native <title> tooltips for every sampled point.
  for (const c of coords) {
    const hit = svgEl("circle", { cx: c.x, cy: c.y, r: "7", fill: "transparent" });
    const title = svgEl("title");
    title.textContent = `${shortDate(c.point.at)} · ${valueFormatter(Number(c.point[valueKey]))}`;
    hit.append(title);
    svg.append(hit);
  }
  return svg;
}
