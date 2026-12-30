// @vitest-environment jsdom
import { it, expect, vi, afterEach } from "vitest";
import { render, screen, cleanup, fireEvent } from "@testing-library/react";
import { api, type Profile } from "../identity/client";
import { Administration } from "./Administration";
vi.mock("../identity/client", () => ({ api: vi.fn() }));
afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});
const me: Profile = {
  accountId: "test",
  activeRole: "ADMIN",
  email: "",
  displayName: "",
  roles: ["ADMIN"],
  permissions: ["analytics.civic", "analytics.export"],
  addresses: [],
};
const page = {
  items: [],
  total: 0,
  freshness: { since: "today", asOf: "now", stale: true },
};
it("does not expose finance or admin policies to civic operators", () => {
  render(<Administration me={me} />);
  expect(screen.queryByText("Captured INR")).toBeNull();
  expect(screen.queryByText("View policy history")).toBeNull();
  expect(screen.queryByText("Account directory")).toBeNull();
});
it("does not keep controls in citizen mode", () => {
  render(<Administration me={{ ...me, activeRole: "CITIZEN" }} />);
  expect(screen.queryByText("Run report")).toBeNull();
});
it("requires fresh data for exports", async () => {
  vi.mocked(api).mockResolvedValue(page);
  render(<Administration me={me} />);
  fireEvent.click(screen.getByText("Run report"));
  await screen.findByText(/Stale or incomplete/);
  expect(screen.queryByText("Export CSV")).toBeNull();
});
it("clears the previous report on a changed filter", async () => {
  vi.mocked(api).mockResolvedValue({
    ...page,
    freshness: { ...page.freshness, stale: false },
  });
  render(<Administration me={me} />);
  fireEvent.click(screen.getByText("Run report"));
  await screen.findByText("Export CSV");
  fireEvent.change(screen.getByLabelText("Exact bucket"), {
    target: { value: "cell_19_72" },
  });
  expect(screen.queryByText("Export CSV")).toBeNull();
});
