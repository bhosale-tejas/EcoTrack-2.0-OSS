// @vitest-environment jsdom
import { it, expect, vi } from "vitest";
import { render, screen, fireEvent, cleanup } from "@testing-library/react";
import { AdminFactor } from "./AdminFactor";
import { api } from "./client";
vi.mock("./client", () => ({ api: vi.fn() }));
it("requires confirmation before showing one-time codes and opening administration", async () => {
  const done = vi.fn();
  render(<AdminFactor done={done} close={() => {}} />);
  vi.mocked(api)
    .mockResolvedValueOnce({ status: "PENDING", secret: "fixture" })
    .mockResolvedValueOnce({ status: "ADMIN", recoveryCodes: ["once"] });
  fireEvent.click(screen.getByText("Set up authenticator"));
  fireEvent.change(screen.getByLabelText("Current password"), {
    target: { value: "fixture" },
  });
  fireEvent.click(screen.getByText("Continue"));
  await screen.findByText("fixture");
  expect(done).not.toHaveBeenCalled();
  fireEvent.change(screen.getByLabelText("Authenticator code"), {
    target: { value: "123456" },
  });
  fireEvent.click(screen.getByText("Continue"));
  await screen.findByText("once");
  expect(screen.queryByText("fixture")).toBeNull();
  fireEvent.click(screen.getByText("Continue to administration"));
  expect(done).toHaveBeenCalledTimes(1);
  cleanup();
});
