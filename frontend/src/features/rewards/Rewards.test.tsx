// @vitest-environment jsdom
import { it, expect, vi, afterEach } from "vitest";
import { render, screen, fireEvent, cleanup } from "@testing-library/react";
import { Rewards } from "./Rewards";
import { api, ApiError } from "../identity/client";
vi.mock("../identity/client", async (original) => ({
  ...(await original<typeof import("../identity/client")>()),
  api: vi.fn(),
}));
afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});
it("never enables spending lifetime XP", async () => {
  const client = vi
    .mocked(api)
    .mockResolvedValue({ items: [], nextCursor: null })
    .mockResolvedValueOnce({
      xp: 5000,
      balance: 0,
      level: 51,
      streak: 1,
      listed: false,
      alias: "Leaf-example",
      coupons: [],
      redemptions: [],
      dailyRemaining: 50,
    })
    .mockResolvedValueOnce({ items: [], nextCursor: null })
    .mockResolvedValueOnce({
      items: [
        {
          title: "Demo",
          rewardId: "one",
          points: 1,
          stock: 1,
          funding: 1,
          expires: "2099-01-01",
        },
      ],
      nextCursor: null,
    });
  render(<Rewards admin={false} />);
  expect(client).not.toHaveBeenCalled();
  fireEvent.click(screen.getByText("Open rewards"));
  const reserve = await screen.findByText("Reserve for 1 point");
  expect((reserve as HTMLButtonElement).disabled).toBeTruthy();
  expect(screen.getByText("Join leaderboard")).toBeTruthy();
  expect(screen.queryByText("Ledger correction")).toBeNull();
});
it("does not display operations after denial", async () => {
  vi.mocked(api).mockRejectedValue(new ApiError(403));
  render(<Rewards admin />);
  fireEvent.click(screen.getByText("Open rewards"));
  expect((await screen.findByRole("alert")).textContent).toContain(
    "Access denied",
  );
  expect(screen.queryByText("Publish policy")).toBeNull();
});
