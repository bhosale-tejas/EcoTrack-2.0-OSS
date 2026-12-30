import { Orders } from "../orders/Orders";
import { useEffect, useState, useRef, type ReactNode } from "react";
import { Leaf, ShoppingBag, Heart, Package, Star } from "lucide-react";
import { api, ApiError, type Profile } from "../identity/client";

type Page<T> = { items: T[]; nextCursor: string | null };
type Category = { categoryId: string; name: string };
type Product = {
  productId: string;
  title: string;
  description: string;
  price: string;
  listPrice: string;
  stock: number;
  available: number;
  threshold: number;
  lowStock: boolean;
  version: number;
  category: string;
  categoryId: string;
  imageIds: string[];
  archived: boolean;
  rating: number;
  ratings: number;
  quantity: number;
  subtotal: string;
  valid: boolean;
  eligibleLines?: string[];
};
type Rating = {
  reviewId: string;
  title: string;
  comment: string;
  rating: number;
};
type Offer = {
  offerId: string;
  title: string;
  discount: string;
  starts: string;
  ends: string;
};
type Month = { period: string; total: string; units: number; lines: number };
const send = <T,>(path: string, method = "GET", data?: unknown) =>
  api<T>(path, method, data, "commerce");
async function all<T>(path: string) {
  let cursor: string | null = null;
  const rows: T[] = [];
  do {
    const page: Page<T> = await send(
      path +
        "?limit=100" +
        (cursor ? "&cursor=" + encodeURIComponent(cursor) : ""),
    );
    rows.push(...page.items);
    cursor = page.nextCursor;
  } while (cursor);
  return rows;
}
const url = (id: string) => "/api/v1/commerce/files/" + id;
const field = (f: FormData, k: string) => String(f.get(k) ?? "").trim();
const inr = (v: string) => "₹" + v;
const minor = (v: string) => BigInt(v.replace(".", ""));
const format = (n: bigint) =>
  "₹" + n / 100n + "." + (n % 100n).toString().padStart(2, "0");

function Form({
  label,
  children,
  save,
}: {
  label: string;
  children?: ReactNode;
  save: (f: FormData) => Promise<boolean>;
}) {
  const [busy, set] = useState(false);
  return (
    <form
      className="grid gap-3"
      onSubmit={async (e) => {
        e.preventDefault();
        if (busy) return;
        const el = e.currentTarget;
        set(true);
        try {
          if (await save(new FormData(el))) el.reset();
        } finally {
          set(false);
        }
      }}
    >
      {children}
      <button className="action" disabled={busy}>
        {busy ? "Saving…" : label}
      </button>
    </form>
  );
}
function Editor({
  p,
  categories,
  commit,
}: {
  p?: Product;
  categories: Category[];
  commit: (work: () => Promise<unknown>) => Promise<boolean>;
}) {
  return (
    <Form
      label={p ? "Update product" : "Publish product"}
      save={(f) =>
        commit(async () => {
          const imageIds = f.getAll("keep").map(String);
          const files = f
            .getAll("photos")
            .filter(
              (file): file is File => file instanceof File && !!file.name,
            );
          if (files.length + imageIds.length > 8)
            throw Error("Choose up to eight images.");
          for (const file of files) {
            const data = new FormData();
            data.set("file", file);
            imageIds.push(
              (await send<{ fileId: string }>("files", "POST", data)).fileId,
            );
          }
          return send(
            p ? "products/" + p.productId : "products",
            p ? "PATCH" : "POST",
            {
              title: field(f, "title"),
              description: field(f, "description"),
              price: field(f, "price"),
              stock: Number(f.get("stock")),
              threshold: Number(f.get("threshold")),
              categoryId: f.get("category"),
              version: p?.version,
              imageIds,
            },
          );
        })
      }
    >
      <label>
        Product name
        <input required maxLength={191} name="title" defaultValue={p?.title} />
      </label>
      <label>
        Product description
        <textarea
          className="border rounded-xl p-2 block w-full"
          maxLength={4000}
          name="description"
          defaultValue={p?.description}
        />
      </label>
      <label>
        Product category
        <select name="category" required defaultValue={p?.categoryId}>
          {categories.map((c) => (
            <option key={c.categoryId} value={c.categoryId}>
              {c.name}
            </option>
          ))}
        </select>
      </label>
      <label>
        Price in INR
        <input
          name="price"
          required
          inputMode="decimal"
          pattern="[0-9]{1,17}[.][0-9]{2}"
          placeholder="120.00"
          defaultValue={p?.listPrice}
        />
      </label>
      <div className="grid grid-cols-2 gap-2">
        <label>
          Stock
          <input
            type="number"
            name="stock"
            required
            min={0}
            defaultValue={p?.stock}
          />
        </label>
        <label>
          Low-stock threshold
          <input
            name="threshold"
            type="number"
            required
            min={0}
            defaultValue={p?.threshold ?? 5}
          />
        </label>
      </div>
      {p?.imageIds.map((id) => (
        <label key={id}>
          <input type="checkbox" name="keep" value={id} defaultChecked /> Keep
          image <img alt="" className="inline w-16" src={url(id)} />
        </label>
      ))}
      <label>
        Product images · PNG/JPEG, 5 MiB each
        <input
          type="file"
          name="photos"
          multiple
          accept="image/png,image/jpeg"
        />
      </label>
    </Form>
  );
}
export function Market({ me }: { me: Profile }) {
  const seller = me.activeRole === "SELLER",
    admin = me.activeRole === "ADMIN";
  const [tab, setTab] = useState(
    admin ? "reviews" : seller ? "sellers/me/inventory" : "products",
  );
  const [rows, setRows] = useState<Product[]>([]),
    [cats, setCats] = useState<Category[]>([]),
    [ratings, setRatings] = useState<Rating[]>([]),
    [offers, setOffers] = useState<Offer[]>([]),
    [months, setMonths] = useState<Month[]>([]);
  const [detail, setDetail] = useState<Product>(),
    [query, filter] = useState(""),
    [next, setNext] = useState<string | null>(null),
    [message, tell] = useState(""),
    [loading, load] = useState(true),
    [low, alertCount] = useState(0);
  const seq = useRef(0);
  const catalog = tab === "products" || tab === "sellers/me/inventory";
  const error = (e: unknown) =>
    tell(
      e instanceof ApiError && e.status === 409
        ? "Availability, offer or version conflict. Refresh and check the current values."
        : e instanceof Error
          ? e.message
          : "Request failed.",
    );
  async function refresh(cursor?: string) {
    const n = ++seq.current;
    load(true);
    setDetail(undefined);
    try {
      if (admin) {
        const reviews = await all<Rating>("reviews");
        if (n === seq.current) setRatings(reviews);
        return;
      }
      if (seller && tab === "sales") {
        const [a, b] = await Promise.all([
          all<Month>("sellers/me/sales"),
          all<Offer>("sellers/me/offers"),
        ]);
        if (n === seq.current) {
          setMonths(a);
          setOffers(b);
        }
        return;
      }
      const params = new URLSearchParams(query);
      params.set("limit", "8");
      if (cursor) params.set("cursor", cursor);
      const [page, categories, alerts] = await Promise.all([
        send<Page<Product>>(tab + "?" + params),
        all<Category>("categories"),
        seller
          ? send<Page<Product>>("sellers/me/inventory?filter=low&limit=100")
          : undefined,
      ]);
      if (n !== seq.current) return;
      setCats(categories);
      alertCount(alerts?.items.length ?? 0);
      setRows((old) => (cursor ? [...old, ...page.items] : page.items));
      setNext(page.nextCursor);
    } catch (e) {
      if (n === seq.current) {
        setRows([]);
        setRatings([]);
        setMonths([]);
        setOffers([]);
        setCats([]);
        error(e);
      }
    } finally {
      if (n === seq.current) load(false);
    }
  }
  useEffect(() => {
    void refresh();
    return () => {
      seq.current++;
    };
  }, [tab, query]);
  const [saving, setSaving] = useState(false);
  async function commit(work: () => Promise<unknown>) {
    setSaving(true);
    tell("");
    try {
      await work();
      tell("Marketplace updated.");
      await refresh();
      return true;
    } catch (e) {
      error(e);
      return false;
    } finally {
      setSaving(false);
    }
  }
  async function show(id: string) {
    const n = ++seq.current;
    try {
      const [p, r] = await Promise.all([
        send<Product>("products/" + id),
        all<Rating>("products/" + id + "/reviews"),
      ]);
      if (n === seq.current) {
        setDetail(p);
        setRatings(r);
      }
    } catch (e) {
      error(e);
    }
  }
  const change = (path: string, method: string, data?: unknown) =>
    commit(() => send(path, method, data));
  const nav = seller
    ? [
        ["sellers/me/inventory", "Inventory"],
        ["sales", "Sales & offers"],
      ]
    : [
        ["products", "Catalog"],
        ["cart", "Cart"],
        ["wishlist", "Wishlist"],
      ];
  function quantity(p: Product) {
    return (
      <Form
        label={tab === "cart" ? "Update quantity" : "Add to cart"}
        save={(f) =>
          change("cart/" + p.productId, "PUT", {
            quantity: Number(f.get("quantity")),
          })
        }
      >
        <label>
          Quantity
          <input
            name="quantity"
            type="number"
            required
            defaultValue={p.quantity ?? 1}
            min={1}
            max={p.available}
          />
        </label>
      </Form>
    );
  }
  function rating(r: Rating) {
    return (
      <div className="border-t pt-3" key={r.reviewId}>
        <strong>
          {r.title} · {r.rating}/5
        </strong>
        <p>{r.comment}</p>
        {admin && (
          <Form
            label="Moderate review"
            save={(f) =>
              change("reviews/" + r.reviewId, "PATCH", Object.fromEntries(f))
            }
          >
            <label>
              Decision
              <select name="decision">
                <option value="APPROVE">Approve</option>
                <option value="REJECT">Reject</option>
              </select>
            </label>
            <label>
              Reason
              <input name="reason" maxLength={191} required />
            </label>
          </Form>
        )}
      </div>
    );
  }
  return (
    <section
      inert={saving}
      aria-busy={loading || saving}
      className="mb-8 grid gap-4"
      aria-label="Green Marketplace"
    >
      {buyerAccess(me) && <Orders me={me} onChange={() => void refresh()} />}
      <div className="rounded-2xl bg-[#e2efd6] p-5 grid gap-4">
        <div className="flex gap-3 flex-wrap items-center">
          <Leaf />
          <h2 className="font-semibold text-2xl">Green Marketplace</h2>
          <button className="ml-auto underline" onClick={() => refresh()}>
            Refresh market
          </button>
        </div>
        {!admin && (
          <div className="flex flex-wrap gap-2">
            {nav.map(([id, name]) => (
              <button
                key={id}
                className="px-4 py-2 rounded-full flex gap-2 items-center aria-pressed:bg-green-950 aria-pressed:text-white"
                aria-pressed={id === tab}
                onClick={() => {
                  setTab(id);
                  filter("");
                  tell("");
                }}
              >
                {id === "cart" ? (
                  <ShoppingBag size={16} />
                ) : id === "wishlist" ? (
                  <Heart size={16} />
                ) : (
                  <Package size={16} />
                )}
                {name}
              </button>
            ))}
          </div>
        )}
        {seller && low > 0 && (
          <button
            className="text-left font-semibold underline"
            onClick={() => {
              setTab(nav[0][0]);
              filter("filter=low");
            }}
          >
            Low stock · {low}
            {low === 100 ? "+" : ""} {low === 1 ? "product" : "products"}
          </button>
        )}
        <p role="status">{loading ? "Loading marketplace…" : message}</p>
      </div>
      {!loading &&
        (admin ? (
          <div className="panel">
            <h2>Pending product reviews</h2>
            {ratings.length ? ratings.map(rating) : "No pending reviews."}
          </div>
        ) : tab === "sales" ? (
          <div className="grid md:grid-cols-2 gap-4">
            <div className="panel">
              <h2>Verified sales</h2>
              {months.length
                ? months.map((m) => (
                    <div key={m.period}>
                      <strong>
                        {m.period} · {inr(m.total)}
                      </strong>
                      <p>
                        {m.units} units · {m.lines} delivered lines
                      </p>
                    </div>
                  ))
                : "No verified deliveries."}
            </div>
            <div className="panel">
              <h2>Active & scheduled offers</h2>
              {offers.length
                ? offers.map((o) => (
                    <div key={o.offerId}>
                      <strong>
                        {o.title} · {inr(o.discount)} off
                      </strong>
                      <p>
                        {new Date(o.starts).toLocaleString()} –{" "}
                        {new Date(o.ends).toLocaleString()}
                      </p>
                      <button
                        className="underline"
                        onClick={() => change("offers/" + o.offerId, "DELETE")}
                      >
                        Cancel offer
                      </button>
                    </div>
                  ))
                : "No offers."}
            </div>
          </div>
        ) : detail ? (
          <div className="panel">
            <button
              className="underline text-left"
              onClick={() => setDetail(undefined)}
            >
              ← Back to list
            </button>
            <h2>{detail.title}</h2>
            <p>
              {detail.category} · {detail.available} available ·{" "}
              {inr(detail.price)}
            </p>
            <p>{detail.description}</p>
            <div className="flex flex-wrap gap-2">
              {detail.imageIds.map((id) => (
                <img
                  className="max-h-64 max-w-full"
                  key={id}
                  src={url(id)}
                  alt={detail.title}
                />
              ))}
            </div>
            {detail.available > 0 && quantity(detail)}
            <h3 className="font-semibold">Verified reviews</h3>
            {ratings.length ? ratings.map(rating) : "No published reviews."}
            {detail.eligibleLines?.length ? (
              <Form
                label="Submit review"
                save={(f) =>
                  change("products/" + detail.productId + "/reviews", "POST", {
                    orderLineId: detail.eligibleLines![0],
                    rating: Number(f.get("rating")),
                    comment: f.get("comment"),
                  })
                }
              >
                <label>
                  Rating
                  <select name="rating">
                    {[5, 4, 3, 2, 1].map((n) => (
                      <option key={n}>{n}</option>
                    ))}
                  </select>
                </label>
                <label>
                  Comment
                  <input name="comment" maxLength={2000} required />
                </label>
              </Form>
            ) : (
              <p>Reviews require an eligible verified delivery.</p>
            )}
          </div>
        ) : (
          <>
            {seller && (
              <div className="grid md:grid-cols-2 gap-3 items-start">
                <details className="panel">
                  <summary className="cursor-pointer font-semibold">
                    Manage categories
                  </summary>
                  <Form
                    label="Create category"
                    save={(f) =>
                      change("categories", "POST", Object.fromEntries(f))
                    }
                  >
                    <label>
                      Category name
                      <input name="name" required maxLength={191} />
                    </label>
                  </Form>
                  {cats.map((c) => (
                    <div key={c.categoryId} className="mt-4">
                      <Form
                        label="Rename category"
                        save={(f) =>
                          change(
                            "categories/" + c.categoryId,
                            "PATCH",
                            Object.fromEntries(f),
                          )
                        }
                      >
                        <label>
                          Category
                          <input name="name" required defaultValue={c.name} />
                        </label>
                      </Form>
                      <button
                        className="underline"
                        onClick={() =>
                          change("categories/" + c.categoryId, "DELETE")
                        }
                      >
                        Archive category
                      </button>
                    </div>
                  ))}
                </details>
                <details className="panel">
                  <summary className="font-semibold cursor-pointer">
                    New product
                  </summary>
                  {cats.length ? (
                    <Editor categories={cats} commit={commit} />
                  ) : (
                    "Create a category first."
                  )}
                </details>
              </div>
            )}
            {catalog && (
              <form
                className="panel"
                onSubmit={(e) => {
                  e.preventDefault();
                  const q = new URLSearchParams();
                  new FormData(e.currentTarget).forEach((v, k) => {
                    if (v) q.set(k, String(v));
                  });
                  filter(q.toString());
                }}
              >
                <div className="grid md:grid-cols-3 gap-2">
                  <label>
                    Search products
                    <input
                      name="q"
                      defaultValue={new URLSearchParams(query).get("q") ?? ""}
                    />
                  </label>
                  <label>
                    Category filter
                    <select
                      name="categoryId"
                      defaultValue={
                        new URLSearchParams(query).get("categoryId") ?? ""
                      }
                    >
                      <option value="">All categories</option>
                      {cats.map((c) => (
                        <option key={c.categoryId} value={c.categoryId}>
                          {c.name}
                        </option>
                      ))}
                    </select>
                  </label>
                  <label>
                    Availability
                    <select
                      name="filter"
                      defaultValue={
                        new URLSearchParams(query).get("filter") ?? ""
                      }
                    >
                      <option value="">All</option>
                      <option value="stock">In stock</option>
                      <option value="offers">On offer</option>
                      {seller && <option value="low">Low stock</option>}
                    </select>
                  </label>
                  {["min", "max"].map((k) => (
                    <label key={k}>
                      {k === "min" ? "Minimum" : "Maximum"} INR
                      <input
                        name={k}
                        type="number"
                        min={0}
                        step=".01"
                        defaultValue={new URLSearchParams(query).get(k) ?? ""}
                      />
                    </label>
                  ))}
                  <label>
                    Sort
                    <select
                      name="sort"
                      defaultValue={
                        new URLSearchParams(query).get("sort") ?? "newest"
                      }
                    >
                      <option value="newest">Newest</option>
                      <option value="price">Price ascending</option>
                      <option value="-price">Price descending</option>
                    </select>
                  </label>
                </div>
                <button className="action">Apply filters</button>
              </form>
            )}
            {tab === "cart" && (
              <p>
                Available subtotal ·{" "}
                {format(
                  rows
                    .filter((p) => p.valid)
                    .reduce((n, p) => n + minor(p.subtotal), 0n),
                )}
                {next ? " (loaded items)" : ""} · No reservations
              </p>
            )}
            {!rows.length && <p className="panel">No items here.</p>}
            <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3 items-start">
              {rows.map((p) => (
                <article
                  key={p.productId}
                  className="panel min-w-0 break-words"
                >
                  {p.imageIds.length > 0 && (
                    <img
                      alt={p.title}
                      className="object-contain rounded-xl bg-stone-50 h-44"
                      src={url(p.imageIds[0])}
                    />
                  )}
                  <span className="text-xs uppercase tracking-wider">
                    {p.category}
                  </span>
                  <h3 className="font-semibold text-xl">{p.title}</h3>
                  <div className="flex flex-wrap gap-2 items-center">
                    <strong>{inr(p.price)}</strong>
                    {p.price !== p.listPrice && <del>{inr(p.listPrice)}</del>}
                    <Star size={16} />
                    {p.ratings ? p.rating.toFixed(1) : "—"} ({p.ratings})
                  </div>
                  <p>
                    {p.archived ? "Archived" : p.available + " available"}{" "}
                    {p.lowStock && " · Low stock"}
                  </p>
                  {seller ? (
                    !p.archived && (
                      <>
                        <details>
                          <summary className="cursor-pointer">
                            Edit product & stock
                          </summary>
                          <Editor p={p} categories={cats} commit={commit} />
                        </details>
                        <details>
                          <summary className="cursor-pointer">
                            Schedule offer
                          </summary>
                          <Form
                            label="Save offer"
                            save={(f) =>
                              change("offers", "POST", {
                                productId: p.productId,
                                discount: field(f, "discount"),
                                starts: new Date(
                                  field(f, "starts"),
                                ).toISOString(),
                                ends: new Date(field(f, "ends")).toISOString(),
                              })
                            }
                          >
                            <label>
                              INR off
                              <input
                                required
                                name="discount"
                                pattern="[0-9]+[.][0-9]{2}"
                                placeholder="10.00"
                              />
                            </label>
                            <label>
                              Starts
                              <input
                                type="datetime-local"
                                required
                                name="starts"
                              />
                            </label>
                            <label>
                              Ends
                              <input
                                type="datetime-local"
                                required
                                name="ends"
                              />
                            </label>
                          </Form>
                        </details>
                        <button
                          className="underline"
                          onClick={() => {
                            if (confirm("Archive this product?"))
                              void change("products/" + p.productId, "DELETE");
                          }}
                        >
                          Archive product
                        </button>
                      </>
                    )
                  ) : (
                    <>
                      {!p.archived && (
                        <button
                          className="underline"
                          onClick={() => show(p.productId)}
                        >
                          View product
                        </button>
                      )}
                      {tab === "cart" && (
                        <p>
                          {p.quantity} units ·{" "}
                          {p.valid ? inr(p.subtotal) : "Availability changed"}
                        </p>
                      )}
                      {!!p.available && quantity(p)}
                      {tab === "products" ? (
                        <button
                          onClick={() =>
                            change("wishlist/" + p.productId, "PUT")
                          }
                        >
                          Save to wishlist
                        </button>
                      ) : (
                        <button
                          onClick={() =>
                            change(tab + "/" + p.productId, "DELETE")
                          }
                        >
                          Remove from {tab}
                        </button>
                      )}
                    </>
                  )}
                </article>
              ))}
            </div>
            {next && (
              <button className="action" onClick={() => refresh(next)}>
                Load more products
              </button>
            )}
          </>
        ))}
    </section>
  );
}
function buyerAccess(me: Profile) {
  return (
    ["SELLER", "CITIZEN"].includes(me.activeRole) ||
    me.permissions.some((p) => p.startsWith("finance."))
  );
}
