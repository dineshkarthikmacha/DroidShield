import { useEffect, useRef } from "react";
import L from "leaflet";
import type { LocationSample } from "../types/droidshield";

interface LiveMapProps {
  latest?: LocationSample;
  history: LocationSample[];
}

export function LiveMap({ latest, history }: LiveMapProps) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const mapRef = useRef<L.Map | null>(null);
  const layerGroupRef = useRef<L.LayerGroup | null>(null);

  useEffect(() => {
    if (!containerRef.current || mapRef.current) return;

    const hasInitialFix = Boolean(
      latest &&
      Number.isFinite(latest.latitude) &&
      Number.isFinite(latest.longitude) &&
      latest.latitude >= -90 && latest.latitude <= 90 &&
      latest.longitude >= -180 && latest.longitude <= 180 &&
      !(latest.latitude === 0 && latest.longitude === 0),
    );
    const initialCenter: [number, number] = hasInitialFix && latest
      ? [latest.latitude, latest.longitude]
      : [20.5937, 78.9629];

    const map = L.map(containerRef.current, {
      center: initialCenter,
      zoom: hasInitialFix ? 14 : 5,
      zoomControl: true,
    });

    L.tileLayer("https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png", {
      attribution: "&copy; OpenStreetMap contributors",
      maxZoom: 19,
    }).addTo(map);

    layerGroupRef.current = L.layerGroup().addTo(map);
    mapRef.current = map;

    return () => {
      map.remove();
      mapRef.current = null;
      layerGroupRef.current = null;
    };
  }, []);

  useEffect(() => {
    const map = mapRef.current;
    const group = layerGroupRef.current;
    if (!map || !group) return;

    group.clearLayers();

    if (history.length > 1) {
      const coords = history.map((pt) => [pt.latitude, pt.longitude] as [number, number]);
      L.polyline(coords, {
        color: "#22d3ee",
        weight: 3,
        opacity: 0.8,
        dashArray: "6 6",
      }).addTo(group);

      history.slice(1).forEach((pt) => {
        L.circleMarker([pt.latitude, pt.longitude], {
          radius: 5,
          color: "#06b6d4",
          fillColor: "#0e7490",
          fillOpacity: 0.85,
        })
          .bindPopup(
            `Historical fix<br/>${pt.latitude.toFixed(5)}, ${pt.longitude.toFixed(5)}<br/>${new Date(pt.recordedAtEpochMs).toLocaleString()}`,
          )
          .addTo(group);
      });
    }

    const hasValidFix = Boolean(
      latest &&
      Number.isFinite(latest.latitude) &&
      Number.isFinite(latest.longitude) &&
      latest.latitude >= -90 && latest.latitude <= 90 &&
      latest.longitude >= -180 && latest.longitude <= 180 &&
      !(latest.latitude === 0 && latest.longitude === 0),
    );

    if (latest && hasValidFix) {
      L.circle([latest.latitude, latest.longitude], {
        radius: Math.max(latest.accuracyMeters ?? 0, 15),
        color: "#10b981",
        fillColor: "#10b981",
        fillOpacity: 0.15,
        weight: 1,
      }).addTo(group);

      L.circleMarker([latest.latitude, latest.longitude], {
        radius: 8,
        color: "#ecfdf5",
        fillColor: "#10b981",
        fillOpacity: 1,
        weight: 2,
      })
        .bindPopup(
          `<strong>Last Known Location</strong><br/>${latest.latitude.toFixed(5)}, ${latest.longitude.toFixed(5)}<br/>${latest.accuracyMeters !== undefined ? `±${Math.round(latest.accuracyMeters)}m` : "accuracy not reported"}${latest.provider ? ` (${latest.provider})` : ""}`,
        )
        .addTo(group);

      map.setView([latest.latitude, latest.longitude], 15);
    }
  }, [latest, history]);

  const ageMs = latest ? Math.max(0, Date.now() - latest.recordedAtEpochMs) : Number.POSITIVE_INFINITY;
  const freshness = ageMs <= 5 * 60_000 ? "CURRENT" : ageMs <= 30 * 60_000 ? "STALE" : "OLD";

  return (
    <div className="relative">
      <div
        ref={containerRef}
        className="h-[420px] w-full rounded-xl border border-slate-800 bg-slate-950"
      />
      {!latest && (
        <div className="pointer-events-none absolute inset-0 flex items-center justify-center">
          <div className="rounded-lg border border-amber-500/40 bg-slate-950/95 px-4 py-3 text-center shadow-xl">
            <p className="text-sm font-semibold text-amber-300">No device coordinates received</p>
            <p className="mt-1 text-xs text-slate-400">Map is showing a neutral India overview, not the device location.</p>
          </div>
        </div>
      )}
      {latest && (
        <div className="absolute left-3 top-3 z-[500] rounded-md border border-slate-700 bg-slate-950/95 px-3 py-2 text-[11px] shadow-lg">
          <p className={freshness === "CURRENT" ? "font-semibold text-emerald-300" : "font-semibold text-amber-300"}>
            {freshness} LOCATION
          </p>
          <p className="mt-1 text-slate-300">Recorded {new Date(latest.recordedAtEpochMs).toLocaleString()}</p>
          <p className="text-slate-400">{latest.accuracyMeters !== undefined ? `Accuracy ±${Math.round(latest.accuracyMeters)} m` : "Accuracy not reported"}</p>
        </div>
      )}
    </div>
  );
}
