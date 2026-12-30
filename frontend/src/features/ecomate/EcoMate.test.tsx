// @vitest-environment jsdom
import { afterEach, expect, it, vi } from "vitest";
import { render, screen, cleanup, fireEvent } from "@testing-library/react";
import { EcoMate } from "./EcoMate";
import { api, ApiError } from "../identity/client";
vi.mock("../identity/client", async (original) => ({
  ...(await original<typeof import("../identity/client")>()),
  api: vi.fn(),
}));
afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});
it("keeps private history behind an explicit action and handles quota errors", async () => {
  const client = vi
    .mocked(api)
    .mockResolvedValue({ items: [], nextCursor: null });
  render(<EcoMate admin={false} />);
  expect(client).not.toHaveBeenCalled();
  fireEvent.click(screen.getByText("Open EcoMate"));
  await screen.findByText("No requests today");
  fireEvent.click(screen.getByText("Classify waste"));
  fireEvent.change(screen.getByLabelText("Item description"), {
    target: { value: "paper" },
  });
  client.mockRejectedValueOnce(new ApiError(429));
  fireEvent.click(screen.getByText("Identify items"));
  expect((await screen.findByRole("alert")).textContent).toContain(
    "Limit reached",
  );
  expect(client).toHaveBeenLastCalledWith(
    "classifications",
    "POST",
    expect.objectContaining({ description: "paper", locale: "en" }),
    "ecomate",
  );
  expect(screen.queryByText("Publish prompt")).toBeNull();
});
it("keeps management controls hidden on a denied response", async () => {
  vi.mocked(api).mockRejectedValue(new ApiError(403));
  render(<EcoMate admin />);
  fireEvent.click(screen.getByText("Open EcoMate"));
  expect((await screen.findByRole("alert")).textContent).toContain(
    "Access denied",
  );
  expect(screen.queryByText("Run evaluation")).toBeNull();
});
