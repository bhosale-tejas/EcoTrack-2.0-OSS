import { checkout, type Checkout } from "./checkout";
import { useState, type ReactNode } from "react";
import { ReceiptText } from "lucide-react";
import { api, ApiError, type Profile } from "../identity/client";

type Summary = { purchaseId: string; total: string; status: string };
type Line = {
  orderLineId: string;
  title: string;
  quantity: number;
  unitPrice: string;
  discount: string;
  tax: string;
  total: string;
};
type Entry = { kind: string; credit: string; debit: string; source: string };
type Part = {
  sellerOrderId: string;
  subtotal: string;
  status: string;
  tracking: string;
  eligible: string;
  refunded: string;
  commission: string;
  address?: string;
  items: Line[];
  entries: Entry[];
  returns: {
    returnId: string;
    quantity: number;
    reason: string;
    status: string;
    orderLineId: string;
  }[];
};
type Purchase = Summary & {
  expires: string;
  orders: Part[];
  history: { status: string; at: string }[];
};
type Invoice = {
  invoiceId: string;
  total: string;
  snapshot: { seller: string; address: string; items: Line[] };
};
type Payment = {
  paymentId: string;
  status: string;
  amount: string;
  refunded: string;
  orders: Part[];
};
type Quote = {
  cartVersion: number;
  total: string;
  items: {
    productId: string;
    title: string;
    quantity: number;
    total: string;
  }[];
};
const get = <T,>(path: string) => api<T>(path, "GET", undefined, "commerce");
const send = <T,>(path: string, data?: unknown, method = "POST") =>
  api<T>(path, method, data, "commerce");
async function list<T>(path: string) {
  const result: T[] = [];
  let cursor: string | null = null;
  do {
    const page: { items: T[]; nextCursor: string | null } = await get(
      path +
        "?limit=100" +
        (cursor ? "&cursor=" + encodeURIComponent(cursor) : ""),
    );
    result.push(...page.items);
    cursor = page.nextCursor;
  } while (cursor);
  return result;
}
const reason = (
  <label>
    Reason
    <input name="reason" required maxLength={191} />
  </label>
);
function Action({
  title,
  children,
  run,
}: {
  title: string;
  children?: ReactNode;
  run: (data: FormData) => void;
}) {
  return (
    <form
      className="grid gap-3 border-t pt-3 mt-3"
      onSubmit={(e) => {
        e.preventDefault();
        run(new FormData(e.currentTarget));
      }}
    >
      {children}
      <button className="action">{title}</button>
    </form>
  );
}
function lines(items: Line[]) {
  return items.map((l) => (
    <p key={l.orderLineId}>
      {l.title} × {l.quantity} · ₹{l.total}{" "}
      <small>
        (unit ₹{l.unitPrice}, discount ₹{l.discount}, tax ₹{l.tax})
      </small>
    </p>
  ));
}
export function Orders({
  me,
  onChange,
}: {
  me: Profile;
  onChange?: () => void;
}) {
  const [open, setOpen] = useState(false),
    [busy, loading] = useState(false),
    [message, tell] = useState("");
  const [orders, setOrders] = useState<Summary[]>([]),
    [parts, setParts] = useState<Part[]>([]),
    [payments, setPayments] = useState<Payment[]>([]);
  const [quote, setQuote] = useState<Quote>(),
    [detail, setDetail] = useState<Purchase>(),
    [invoices, setInvoices] = useState<Invoice[]>([]),
    [ledger, setLedger] = useState<Payment>(),
    [payment, setPayment] = useState<Payment>();
  const buyer = me.activeRole === "CITIZEN",
    seller = me.activeRole === "SELLER",
    can = (p: string) => me.permissions.includes("finance." + p);
  async function run(task: () => Promise<void>) {
    if (busy) return;
    loading(true);
    tell("");
    try {
      await task();
    } catch (e) {
      tell(
        e instanceof ApiError && e.status === 503
          ? "Status uncertain. Refresh and reconcile before retrying."
          : e instanceof ApiError && e.status === 409
            ? "Stock, price, order status or eligibility changed. Refresh and try again."
            : e instanceof Error
              ? e.message
              : "Operation failed.",
      );
    } finally {
      loading(false);
    }
  }
  async function refresh() {
    setDetail(undefined);
    setLedger(undefined);
    setQuote(undefined);
    if (buyer) setOrders(await list("purchases"));
    else if (seller) setParts(await list("seller-orders"));
    else if (can("reconcile")) setPayments(await list("reconciliation"));
  }
  async function inspect(id: string) {
    const path = "purchases/" + id;
    const [p, bills, tx] = await Promise.all([
      get<Purchase>(path),
      list<Invoice>(path + "/invoices"),
      list<Payment>(path + "/payments"),
    ]);
    setQuote(undefined);
    setDetail({ ...p, purchaseId: id });
    setInvoices(bills);
    setPayment(tx[0]);
  }
  async function finance(id: string) {
    setLedger(await get("payments/" + id + "/ledger"));
  }
  function command(path: string, body: unknown, method = "POST") {
    return run(async () => {
      await send(path, body, method);
      await refresh();
      if (detail) await inspect(detail.purchaseId);
      if (ledger) await finance(ledger.paymentId);
      onChange?.();
      tell("Order records updated.");
    });
  }
  return (
    <section
      aria-label="Orders and payments"
      className="panel my-5 break-words"
    >
      <div className="flex flex-wrap gap-3 items-center">
        <ReceiptText />
        <h2>
          {buyer
            ? "Orders & checkout"
            : seller
              ? "Order fulfillment"
              : "Payment reconciliation"}
        </h2>
        <button
          className="underline ml-auto"
          disabled={busy}
          onClick={() => {
            setOpen(true);
            void run(refresh);
          }}
        >
          {open ? "Refresh orders" : "Open orders"}
        </button>
      </div>
      <p className="text-xs font-semibold uppercase text-amber-900">
        Development · mock or Razorpay Test Mode · no real money
      </p>
      <p role="status">{busy ? "Loading order records…" : message}</p>
      {open && (
        <div inert={busy} className="grid gap-4">
          {buyer && (
            <>
              <button
                className="action"
                onClick={() =>
                  run(async () => {
                    setDetail(undefined);
                    setQuote(await get<Quote>("checkout-quote"));
                  })
                }
              >
                Review cart for checkout
              </button>
              {quote && (
                <div className="panel">
                  <h3 className="font-bold">Checkout · ₹{quote.total}</h3>
                  {quote.items.map((i) => (
                    <p key={i.productId}>
                      {i.title} × {i.quantity} · ₹{i.total}
                    </p>
                  ))}
                  <Action
                    title="Reserve and place order"
                    run={(f) =>
                      run(async () => {
                        const a = await api<{ addressId: string }>(
                          "accounts/me/addresses",
                          "POST",
                          { address: f.get("address") },
                        );
                        const result = await send<Summary>("checkouts", {
                          addressId: a.addressId,
                          cartVersion: quote.cartVersion,
                        });
                        await refresh();
                        await inspect(result.purchaseId);
                        onChange?.();
                      })
                    }
                  >
                    <label>
                      Delivery address · saved to your profile
                      <input
                        name="address"
                        required
                        maxLength={500}
                        placeholder="Synthetic address only"
                      />
                    </label>
                  </Action>
                </div>
              )}
              <div className="grid gap-2">
                {!orders.length && "No purchases yet."}
                {orders.map((o) => (
                  <button
                    key={o.purchaseId}
                    className="text-left border rounded-xl p-3"
                    onClick={() => run(() => inspect(o.purchaseId))}
                  >
                    {o.purchaseId.slice(0, 8)} · {o.status} · ₹{o.total}
                  </button>
                ))}
              </div>
              {detail && (
                <div className="panel">
                  <h3 className="font-bold">
                    {detail.status} · ₹{detail.total}
                  </h3>
                  {payment && (
                    <p>
                      Payment · {payment.status} · ₹{payment.amount}
                    </p>
                  )}
                  {detail.status === "PENDING_PAYMENT" && (
                    <>
                      <p>
                        Reserved until{" "}
                        {new Date(detail.expires).toLocaleString()}
                      </p>
                      <button
                        className="action"
                        onClick={() =>
                          run(async () => {
                            const m = await send<Checkout>(
                              "purchases/" + detail.purchaseId + "/payments",
                            );
                            await checkout(m, send);
                            await refresh();
                            await inspect(detail.purchaseId);
                            onChange?.();
                          })
                        }
                      >
                        Test payment · ₹{detail.total}
                      </button>
                    </>
                  )}
                  {detail.orders.map((o) => (
                    <div className="border-t py-3" key={o.sellerOrderId}>
                      <strong>
                        {o.status} · ₹{o.subtotal}
                      </strong>
                      {lines(o.items)}
                      {o.tracking && <p>Tracking · {o.tracking}</p>}
                      <p>Refunded ₹{o.refunded}</p>
                      {["CONFIRMED", "PROCESSING"].includes(o.status) && (
                        <Action
                          title="Cancel seller order"
                          run={(f) =>
                            command(
                              "seller-orders/" +
                                o.sellerOrderId +
                                "/cancellations",
                              Object.fromEntries(f),
                            )
                          }
                        >
                          {reason}
                        </Action>
                      )}
                      {o.returns.map((r) => (
                        <p key={r.returnId}>
                          Return · {r.status} · {r.quantity} units
                        </p>
                      ))}
                      {["DELIVERED", "PARTIALLY_RETURNED"].includes(o.status) &&
                        o.items
                          .filter(
                            (l) =>
                              !o.returns.some(
                                (r) => r.orderLineId === l.orderLineId,
                              ),
                          )
                          .map((l) => (
                            <Action
                              key={l.orderLineId}
                              title={"Request return · " + l.title}
                              run={(f) =>
                                command(
                                  "seller-orders/" +
                                    o.sellerOrderId +
                                    "/returns",
                                  {
                                    orderLineId: l.orderLineId,
                                    quantity: Number(f.get("quantity")),
                                    reason: f.get("reason"),
                                  },
                                )
                              }
                            >
                              <label>
                                Return quantity
                                <input
                                  type="number"
                                  name="quantity"
                                  defaultValue={1}
                                  min={1}
                                  max={l.quantity}
                                  required
                                />
                              </label>
                              {reason}
                            </Action>
                          ))}
                    </div>
                  ))}
                  {invoices.map((i) => (
                    <details key={i.invoiceId}>
                      <summary className="cursor-pointer">
                        Invoice {i.invoiceId.slice(0, 8)} · ₹{i.total}
                      </summary>
                      <p>
                        {i.invoiceId} · Seller {i.snapshot.seller}
                      </p>
                      <p>{i.snapshot.address}</p>
                      {lines(i.snapshot.items)}
                      <button
                        onClick={() => window.print()}
                        className="underline"
                      >
                        Print order and invoices
                      </button>
                    </details>
                  ))}
                  <h3 className="font-semibold">History</h3>
                  {detail.history.map((h, i) => (
                    <p key={i}>
                      {new Date(h.at).toLocaleString()} · {h.status}
                    </p>
                  ))}
                </div>
              )}
            </>
          )}
          {seller &&
            (!parts.length
              ? "No seller orders."
              : parts.map((o) => {
                  const next = (
                    {
                      CONFIRMED: "PROCESSING",
                      PROCESSING: "SHIPPED",
                      SHIPPED: "DELIVERED",
                    } as Record<string, string>
                  )[o.status];
                  return (
                    <div key={o.sellerOrderId} className="panel">
                      <strong>
                        {o.sellerOrderId.slice(0, 8)} · {o.status} · ₹
                        {o.subtotal}
                      </strong>
                      {lines(o.items)}
                      <p>
                        {o.address} {o.tracking}
                      </p>
                      <p>
                        Commission ₹{o.commission} · Refunded ₹{o.refunded}
                      </p>
                      {next && (
                        <Action
                          title={"Mark " + next}
                          run={(f) =>
                            command(
                              "seller-orders/" + o.sellerOrderId,
                              { status: next, tracking: f.get("tracking") },
                              "PATCH",
                            )
                          }
                        >
                          <label>
                            Tracking reference
                            <input
                              name="tracking"
                              maxLength={191}
                              required
                              defaultValue={o.tracking}
                            />
                          </label>
                        </Action>
                      )}
                      {o.returns
                        .filter((r) => r.status === "REQUESTED")
                        .map((r) => (
                          <Action
                            key={r.returnId}
                            title="Review return"
                            run={(f) =>
                              command(
                                "returns/" + r.returnId + "/decisions",
                                Object.fromEntries(f),
                              )
                            }
                          >
                            <p>
                              {
                                o.items.find(
                                  (l) => l.orderLineId === r.orderLineId,
                                )?.title
                              }{" "}
                              × {r.quantity} · {r.reason}
                            </p>
                            <label>
                              Decision
                              <select name="decision">
                                <option value="APPROVE">
                                  Received and approved
                                </option>
                                <option value="REJECT">Rejected</option>
                              </select>
                            </label>
                            {reason}
                          </Action>
                        ))}
                    </div>
                  );
                }))}
          {!seller && !buyer && (
            <>
              <Action
                title="Inspect payment"
                run={(f) => run(() => finance(String(f.get("paymentId"))))}
              >
                <label>
                  Payment UUID
                  <input required name="paymentId" pattern="[a-f0-9-]{36}" />
                </label>
              </Action>
              {payments.map((p) => (
                <button
                  className="text-left underline"
                  key={p.paymentId}
                  onClick={() => run(() => finance(p.paymentId))}
                >
                  {p.paymentId} · {p.status} · ₹{p.amount}
                </button>
              ))}
              {ledger && (
                <div className="panel">
                  <strong>
                    {ledger.status} · ₹{ledger.amount} · Refunded ₹
                    {ledger.refunded}
                  </strong>
                  {can("reconcile") && (
                    <Action
                      title="Reconcile capture"
                      run={(f) =>
                        command(
                          "payments/" + ledger.paymentId + "/reconciliation",
                          Object.fromEntries(f),
                        )
                      }
                    >
                      {reason}
                    </Action>
                  )}
                  {ledger.orders.map((o) => (
                    <div key={o.sellerOrderId}>
                      <strong>
                        {o.sellerOrderId} · {o.status} · ₹{o.subtotal}
                      </strong>
                      {o.entries.map((e) => (
                        <p key={e.source}>
                          {e.kind} · Debit ₹{e.debit} · Credit ₹{e.credit}
                        </p>
                      ))}
                      {can("refund") && minorPositive(o.eligible) && (
                        <Action
                          title="Test refund"
                          run={(f) =>
                            command(
                              "payments/" + ledger.paymentId + "/refunds",
                              {
                                sellerOrderId: o.sellerOrderId,
                                ...Object.fromEntries(f),
                              },
                            )
                          }
                        >
                          <label>
                            Eligible INR · {o.eligible}
                            <input
                              name="amount"
                              required
                              pattern="[0-9]+[.][0-9]{2}"
                              defaultValue={o.eligible}
                            />
                          </label>
                          {reason}
                        </Action>
                      )}
                      {can("settle") &&
                        ["DELIVERED", "PARTIALLY_RETURNED"].includes(
                          o.status,
                        ) &&
                        !o.entries.some(
                          (e) => e.kind === "SIMULATED_SETTLEMENT",
                        ) && (
                          <Action
                            title="Simulate settlement"
                            run={(f) =>
                              command("settlements", {
                                sellerOrderId: o.sellerOrderId,
                                reason: f.get("reason"),
                              })
                            }
                          >
                            {reason}
                          </Action>
                        )}
                    </div>
                  ))}
                </div>
              )}
            </>
          )}
        </div>
      )}
    </section>
  );
}
function minorPositive(value: string) {
  return BigInt(value.replace(".", "")) > 0n;
}
