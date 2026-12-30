// @vitest-environment jsdom
import { expect, it, vi } from "vitest";
import {
  render,
  screen,
  fireEvent,
  act,
  cleanup,
} from "@testing-library/react";
import { PrivatePreview } from "./PrivatePreview";
it("requests only on demand and removes the preview after one minute", () => {
  vi.useFakeTimers();
  try {
    render(
      <PrivatePreview
        label="document"
        pages
        path="/api/v1/identity/seller-applications/fixture/document"
      />,
    );
    expect(screen.queryByRole("img")).toBeNull();
    fireEvent.click(screen.getByText("Preview document"));
    expect(screen.getByRole("img").getAttribute("src")).toMatch(/page=1$/);
    fireEvent.click(screen.getByText("Next page"));
    expect(screen.getByRole("img").getAttribute("src")).toMatch(/page=2$/);
    fireEvent.error(screen.getByRole("img"));
    expect(screen.getByRole("status").textContent).toContain("unavailable");
    fireEvent.click(screen.getByText("Previous page"));
    act(() => vi.advanceTimersByTime(60000));
    expect(screen.queryByRole("img")).toBeNull();
  } finally {
    cleanup();
    vi.useRealTimers();
  }
});
