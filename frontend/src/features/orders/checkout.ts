export type Checkout = {
  paymentId: string;
  gatewayOrderId: string;
  amount: string;
  currency: string;
  testKeyId?: string;
};

type Callback = {
  razorpay_order_id: string;
  razorpay_payment_id: string;
  razorpay_signature: string;
};
type Widget = new (options: {
  key: string;
  amount: number;
  currency: string;
  order_id: string;
  name: string;
  handler: (result: Callback) => void;
  modal: { ondismiss: () => void };
}) => { open: () => void };

declare global {
  interface Window {
    Razorpay?: Widget;
  }
}

async function widget() {
  if (!window.Razorpay)
    await new Promise<void>((resolve, reject) => {
      const script = document.createElement("script");
      script.src = "https://checkout.razorpay.com/v1/checkout.js";
      script.onload = () => resolve();
      script.onerror = () => reject(new Error("Test checkout unavailable."));
      document.head.append(script);
    });
  if (!window.Razorpay) throw new Error("Test checkout unavailable.");
  return window.Razorpay;
}

export async function checkout(
  m: Checkout,
  send: (path: string, body?: unknown) => Promise<unknown>,
) {
  const path = "payments/" + m.paymentId;
  if (m.testKeyId === undefined && m.gatewayOrderId.startsWith("order_mock_")) {
    await send(path + "/verification", await send(path + "/mock-capture"));
    return;
  }
  const key = m.testKeyId;
  const amount = Number(m.amount.replace(".", ""));
  if (
    !key ||
    !/^rzp_test_[A-Za-z0-9]+$/.test(key) ||
    !/^order_[A-Za-z0-9]+$/.test(m.gatewayOrderId) ||
    m.currency !== "INR" ||
    !/^\d+\.\d{2}$/.test(m.amount) ||
    !Number.isSafeInteger(amount) ||
    amount <= 0
  )
    throw new Error("Invalid Test Mode order.");
  const Razorpay = await widget();
  const result = await new Promise<Callback>((resolve, reject) => {
    new Razorpay({
      key,
      amount,
      currency: m.currency,
      order_id: m.gatewayOrderId,
      name: "EcoTrack · Test Mode",
      handler: resolve,
      modal: {
        ondismiss: () =>
          reject(
            new Error("Checkout closed. Refresh order status before retrying."),
          ),
      },
    }).open();
  });
  await send(path + "/verification", {
    gatewayOrderId: result.razorpay_order_id,
    gatewayPaymentId: result.razorpay_payment_id,
    signature: result.razorpay_signature,
  });
}
