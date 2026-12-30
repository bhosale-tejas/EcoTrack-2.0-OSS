import { useEffect, useRef, useState } from "react";
import "maplibre-gl/dist/maplibre-gl.css";
import type { Map as CityMap, Marker } from "maplibre-gl";

export function Location() {
  const host = useRef<HTMLDivElement>(null);
  const [point, set] = useState<[number, number]>([73.82, 18.52]);
  const [error, fail] = useState(false);
  useEffect(() => {
    let active = true,
      map: CityMap | undefined,
      marker: Marker | undefined;
    import("maplibre-gl")
      .then(({ Map, Marker }) => {
        if (!active || !host.current) return;
        map = new Map({
          container: host.current,
          center: [73.82, 18.52],
          zoom: 13,
          style: {
            version: 8,
            sources: {
              fixture: {
                type: "geojson",
                data: {
                  type: "FeatureCollection",
                  features: Array.from({ length: 22 }, (_, i) => {
                    const t = ((i % 11) - 5) * 0.005;
                    return {
                      type: "Feature",
                      properties: {},
                      geometry: {
                        type: "LineString",
                        coordinates:
                          i < 11
                            ? [
                                [73.78, 18.52 + t],
                                [73.86, 18.52 + t],
                              ]
                            : [
                                [73.82 + t, 18.48],
                                [73.82 + t, 18.56],
                              ],
                      },
                    };
                  }),
                },
              },
            },
            layers: [
              {
                id: "park",
                type: "background",
                paint: { "background-color": "#dcebe2" },
              },
              {
                id: "streets",
                type: "line",
                source: "fixture",
                paint: { "line-color": "#ffffff", "line-width": 5 },
              },
            ],
          },
        });
        marker = new Marker({ color: "#125748" })
          .setLngLat([73.82, 18.52])
          .addTo(map);
        map.on("click", ({ lngLat }) => {
          marker?.setLngLat(lngLat);
          set([lngLat.lng, lngLat.lat]);
        });
      })
      .catch(() => {
        if (active) fail(true);
      });
    return () => {
      active = false;
      map?.remove();
    };
  }, []);
  return (
    <fieldset>
      <legend className="font-medium mb-2">Location · synthetic grid</legend>
      {!error && (
        <div ref={host} className="h-44 rounded-xl overflow-hidden mb-2" />
      )}
      <p className="text-xs">
        Choose a test point or enter coordinates. Use synthetic data only.
      </p>
      <div className="grid grid-cols-2 gap-3">
        {["Longitude", "Latitude"].map((name, i) => (
          <label key={name}>
            {name}
            <input
              name={name.toLowerCase()}
              key={point[i]}
              required
              type="number"
              min={i ? -90 : -180}
              max={i ? 90 : 180}
              step="any"
              defaultValue={point[i].toFixed(6)}
            />
          </label>
        ))}
      </div>
    </fieldset>
  );
}
