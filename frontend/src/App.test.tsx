// @vitest-environment jsdom
import { it, expect, vi, afterEach } from "vitest";
import {
  render,
  screen,
  cleanup,
  fireEvent,
  waitFor,
} from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";
import { App } from "./features/portals/Portals";
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});
it.each(["Citizen", "Worker", "Seller", "Administrator"])(
  "guards %s without a live session",
  async (label) => {
    vi.stubGlobal("fetch", vi.fn().mockRejectedValue(Error()));
    render(
      <MemoryRouter>
        <App />
      </MemoryRouter>,
    );
    await screen.findByText("Gateway unavailable");
    fireEvent.click(screen.getByText(label));
    expect(await screen.findByText("Connection unavailable.")).toBeTruthy();
    expect(screen.getByText("Sign in").getAttribute("href")).toBe(
      "/oauth2/authorization/eco",
    );
  },
);
it("checks the correlation header before showing success", async () => {
  vi.stubGlobal(
    "fetch",
    vi
      .fn()
      .mockResolvedValue(
        Response.json(
          { service: "identity-service", correlationId: "abc" },
          { headers: { "X-Correlation-ID": "abc" } },
        ),
      ),
  );
  render(
    <MemoryRouter>
      <App />
    </MemoryRouter>,
  );
  expect(await screen.findByText("Gateway connected")).toBeTruthy();
});

it("clears the admin review queue after the active role loses its permission", async () => {
  let authorized = true;
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string) => {
      if (url.endsWith("/accounts/me"))
        return Response.json({
          accountId: "fixture",
          displayName: "Operator",
          email: "operator@example.test",
          activeRole: "ADMIN",
          roles: ["ADMIN"],
          addresses: [],
          permissions: authorized ? ["seller.review"] : [],
        });
      if (url.endsWith("/seller-applications"))
        return Response.json([
          {
            applicationId: "application",
            documentId: "quarantined",
            email: "seller@example.test",
          },
        ]);
      return new Response(null, { status: 503 });
    }),
  );
  render(
    <MemoryRouter initialEntries={["/profile"]}>
      <App />
    </MemoryRouter>,
  );
  await screen.findByText("Seller · seller@example.test");
  authorized = false;
  fireEvent.focus(window);
  await waitFor(() =>
    expect(screen.queryByText("Seller · seller@example.test")).toBeNull(),
  );
});

it("removes private profile content when a renewed request reports expiration", async () => {
  let expired = false;
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string) => {
      if (!url.endsWith("/accounts/me") || expired)
        return new Response(null, { status: 401 });
      return Response.json({
        accountId: "fixture",
        displayName: "Local citizen",
        email: "citizen@example.test",
        roles: ["CITIZEN"],
        activeRole: "CITIZEN",
        permissions: [],
        addresses: [],
      });
    }),
  );
  render(
    <MemoryRouter initialEntries={["/profile"]}>
      <App />
    </MemoryRouter>,
  );
  await screen.findByText("Local citizen");
  expired = true;
  fireEvent.focus(window);
  await screen.findByText("Please sign in again.");
  expect(screen.queryByText("Local citizen")).toBeNull();
});
