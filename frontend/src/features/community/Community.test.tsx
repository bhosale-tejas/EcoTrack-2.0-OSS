// @vitest-environment jsdom
import { it, expect, vi, afterEach } from "vitest";
import { render, screen, cleanup, fireEvent } from "@testing-library/react";
import { api } from "../identity/client";
import { Community } from "./Community";
vi.mock("../identity/client", () => ({ api: vi.fn() }));
afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});
it("keeps a pending membership out of the composer", async () => {
  vi.mocked(api)
    .mockResolvedValueOnce({
      handle: "test",
      items: [
        {
          name: "Secret",
          role: "PENDING",
          visibility: "PRIVATE",
          groupId: "g",
        },
      ],
    })
    .mockResolvedValueOnce({ items: [] });
  render(<Community admin={false} publish={false} moderate={false} />);
  fireEvent.click(screen.getByText("Feed"));
  await screen.findByText("Share post");
  expect(screen.queryByText(/Secret/)).toBeNull();
  expect(screen.queryByText("Settings")).toBeNull();
});
it("keeps case controls away from publishers", async () => {
  vi.mocked(api).mockResolvedValue({ items: [] });
  render(<Community admin publish moderate={false} />);
  fireEvent.click(screen.getByText("Articles"));
  await screen.findByText("Save revision");
  expect(screen.queryByText("Reports")).toBeNull();
});
it("shows a mock flag without acting on it", async () => {
  vi.mocked(api).mockResolvedValue({
    items: [
      { reportId: "r", text: "Test", signal: "MOCK_REVIEW", canReview: true },
    ],
  });
  render(<Community admin moderate publish={false} />);
  fireEvent.click(screen.getByText("Reports"));
  await screen.findByText(/MOCK_REVIEW/);
  expect(api).toHaveBeenCalledTimes(1);
  expect(screen.getByText("Record decision")).toBeTruthy();
  expect(screen.queryByText("Articles")).toBeNull();
});
