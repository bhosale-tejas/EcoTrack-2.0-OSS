// @vitest-environment jsdom
import { afterEach, expect, it, vi } from "vitest";
import {
  render,
  screen,
  cleanup,
  fireEvent,
  waitFor,
} from "@testing-library/react";
import { Carbon } from "./Carbon";
import { api, ApiError } from "../identity/client";
vi.mock("../identity/client", async (original) => ({
  ...(await original<typeof import("../identity/client")>()),
  api: vi.fn(),
}));
afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});
const factor = {
  factorId: "id",
  activity: "transport",
  unit: "km",
  region: "IN",
  coefficient: 0.15,
  revision: 1,
  effective: "2000-01-01",
  source: "Synthetic",
  methodology: "per km",
};
it("loads only on demand and prevents finalizing unsaved changes", async () => {
  const client = vi
    .mocked(api)
    .mockResolvedValue({ items: [] })
    .mockResolvedValueOnce({ items: [factor] })
    .mockResolvedValueOnce({
      items: [
        {
          entryId: "line",
          factor,
          quantity: 10,
          co2e: 1.5,
          period: new Date().toISOString().slice(0, 7),
        },
      ],
    });
  render(<Carbon admin={false} />);
  expect(client).not.toHaveBeenCalled();
  fireEvent.click(screen.getByText("Open Carbon"));
  await screen.findByText("Finalize saved draft");
  await waitFor(() => expect(screen.queryByText("Working…")).toBeNull());
  fireEvent.change(screen.getByLabelText(/transport/i), {
    target: { value: "9" },
  });
  expect(screen.queryByText("Finalize saved draft")).toBeNull();
  expect(screen.queryByText("Source label")).toBeNull();
});
it("keeps factor writes hidden without a successful permissions check", async () => {
  vi.mocked(api).mockRejectedValue(new ApiError(403));
  render(<Carbon admin />);
  fireEvent.click(screen.getByText("Open Carbon"));
  expect((await screen.findByRole("alert")).textContent).toContain(
    "Access denied",
  );
  expect(screen.queryByText("Source label")).toBeNull();
});
it("submits a new revision against the current factor", async () => {
  const client = vi.mocked(api).mockResolvedValue({ items: [factor] });
  render(<Carbon admin />);
  fireEvent.click(screen.getByText("Open Carbon"));
  await screen.findByText("Publish synthetic v2");
  for (const [name, value] of [
    ["kg CO₂e per km", "0.2"],
    ["Effective month", "2025-01"],
    ["Source label", "test"],
    ["Methodology", "per km"],
    ["Revision reason", "test"],
  ]) {
    fireEvent.change(screen.getByLabelText(name), { target: { value } });
  }
  fireEvent.click(screen.getByText("Publish synthetic v2"));
  await screen.findByText("Saved.");
  expect(client).toHaveBeenCalledWith(
    "configuration/id",
    "PUT",
    {
      revision: 2,
      settings: {
        coefficient: 0.2,
        effective: "2025-01-01",
        source: "test",
        methodology: "per km",
      },
      reason: "test",
    },
    "carbon",
  );
});
const french = {
  ...factor,
  factorId: "reference",
  region: "FR",
  unit: "bus km",
  coefficient: 0.1,
  source: "Synthetic FR",
  methodology: "Synthetic test case 1",
  effective: "2026-12-01",
};
it("separates France from India and never submits missing factors", async () => {
  const client = vi
    .mocked(api)
    .mockResolvedValue({ items: [] })
    .mockResolvedValueOnce({ items: [factor, french] });
  render(<Carbon admin={false} />);
  fireEvent.click(screen.getByText("Open Carbon"));
  await screen.findByLabelText("Factor region");
  await waitFor(() => expect(screen.queryByText("Working…")).toBeNull());
  fireEvent.change(screen.getByLabelText("Reporting month"), {
    target: { value: "2025-01" },
  });
  fireEvent.change(screen.getByLabelText("Factor region"), {
    target: { value: "FR" },
  });
  expect(screen.getByText(/No published factor/)).toBeTruthy();
  expect(screen.queryByText("Save monthly draft")).toBeNull();
  fireEvent.change(screen.getByLabelText("Reporting month"), {
    target: { value: "2026-12" },
  });
  expect(screen.getByText(/Synthetic test case 1/)).toBeTruthy();
  fireEvent.change(screen.getByLabelText("Input unit in bus km"), {
    target: { value: "bus m" },
  });
  fireEvent.change(screen.getByLabelText(/transport/i), {
    target: { value: "2000" },
  });
  fireEvent.click(screen.getByText("Save monthly draft"));
  await screen.findByText(/Draft saved/);
  expect(client).toHaveBeenCalledWith(
    "activities",
    "POST",
    {
      activity: "transport",
      unit: "bus m",
      quantity: 2000,
      region: "FR",
      period: "2026-12",
    },
    "carbon",
  );
});
it("publishes only the selected read-only reference with a reason", async () => {
  const client = vi
    .mocked(api)
    .mockResolvedValue({ items: [factor], candidates: [french] });
  render(<Carbon admin />);
  fireEvent.click(screen.getByText("Open Carbon"));
  const reason = await screen.findByLabelText("Review reason");
  fireEvent.change(reason, { target: { value: "Reviewed fixture scope" } });
  fireEvent.click(screen.getByText("Publish synthetic French fixture"));
  await screen.findByText("Saved.");
  expect(client).toHaveBeenCalledWith(
    "configuration/reference",
    "PUT",
    {
      revision: 1,
      reason: "Reviewed fixture scope",
      settings: {
        coefficient: 0.1,
        effective: "2026-12-01",
        source: "Synthetic FR",
        methodology: "Synthetic test case 1",
      },
    },
    "carbon",
  );
});
