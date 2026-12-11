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

    const initialCenter: [number, number] = latest
      ? [latest.latitude, latest.longitude]
      : [17.385044, 78.486671];

    const map = L.map(containerRef.current, {
      center: initialCenter,
      zoom: 14,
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

    if (latest) {
      L.circle([latest.latitude, latest.longitude], {
        radius: Math.max(latest.accuracyMeters, 15),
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
          `<strong>Last Known Location</strong><br/>${latest.latitude.toFixed(5)}, ${latest.longitude.toFixed(5)}<br/>±${Math.round(latest.accuracyMeters)}m (${latest.provider})`,
        )
        .addTo(group);

      map.setView([latest.latitude, latest.longitude], 15);
    }
  }, [latest, history]);

  return (
    <div
      ref={containerRef}
      className="h-[420px] w-full rounded-xl border border-slate-800 bg-slate-950"
    />
  );
}
