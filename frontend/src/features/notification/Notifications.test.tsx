// @vitest-environment jsdom
import { it, expect, vi, afterEach } from "vitest";
import { render, screen, cleanup, fireEvent } from "@testing-library/react";
import { api } from "../identity/client";
import { Notifications, subscribe } from "./Notifications";
vi.mock("../identity/client", () => ({ api: vi.fn() }));
afterEach(() => {
  cleanup();
  vi.resetAllMocks();
  vi.unstubAllGlobals();
});
it("denied permission leaves inbox usable", async () => {
  vi.stubGlobal("Notification", { requestPermission: async () => "denied" });
  await expect(subscribe("mock")).rejects.toThrow("denied");
  expect(api).not.toHaveBeenCalled();
  vi.mocked(api).mockResolvedValue({ items: [] });
  render(<Notifications manage={false} broadcast={false} />);
  fireEvent.click(screen.getByText("Open inbox"));
  await screen.findByText("No notifications yet.");
  expect(screen.queryByText("Broadcast")).toBeNull();
  expect(screen.queryByText("Delivery dashboard")).toBeNull();
});
it("requires independent broadcast permission", () => {
  render(<Notifications manage broadcast={false} />);
  expect(screen.getByText("Delivery dashboard")).toBeTruthy();
  expect(screen.queryByText("Broadcast")).toBeNull();
});
it("closes active streams on unmount", async () => {
  const close = vi.fn();
  vi.stubGlobal(
    "EventSource",
    class {
      close = close;
      addEventListener = vi.fn();
    },
  );
  vi.mocked(api).mockResolvedValue({ items: [] });
  const view = render(<Notifications manage={false} broadcast={false} />);
  fireEvent.click(screen.getByText("Open inbox"));
  await screen.findByText("No notifications yet.");
  view.unmount();
  expect(close).toHaveBeenCalledOnce();
});
it("registers browser subscription using the VAPID key and only posts endpoint and keys", async () => {
  vi.stubGlobal("Notification", { requestPermission: async () => "granted" });
  vi.stubGlobal("PushManager", class {});
  const keys = { auth: "auth", p256dh: "point" };
  const endpoint = "https://push.invalid/browser";
  const unsubscribe = vi.fn();
  const create = vi.fn(async () => ({
    endpoint,
    toJSON: () => ({ keys, expirationTime: null }),
    unsubscribe,
  }));
  const register = vi.fn();
  vi.stubGlobal("navigator", {
    serviceWorker: {
      register,
      ready: Promise.resolve({
        pushManager: { getSubscription: async () => null, subscribe: create },
      }),
    },
  });
  vi.mocked(api).mockResolvedValueOnce({ subscriptionId: "fixture" });
  await subscribe("AQID", true);
  expect(register).toHaveBeenCalledWith("/notification-sw.js");
  expect(create).toHaveBeenCalledWith({
    userVisibleOnly: true,
    applicationServerKey: new Uint8Array([1, 2, 3]),
  });
  expect(api).toHaveBeenCalledWith(
    "subscriptions",
    "POST",
    { endpoint, keys },
    "notification",
  );
  vi.mocked(api).mockRejectedValueOnce(new Error("failed"));
  await expect(subscribe("AQID", true)).rejects.toThrow();
  expect(unsubscribe).toHaveBeenCalledOnce();
});
