// @vitest-environment jsdom
import { afterEach, expect, it, vi } from "vitest";
import { checkout } from "./checkout";
const order = {
  paymentId: "local",
  gatewayOrderId: "order_A",
  testKeyId: "rzp_test_fixture",
  amount: "10.02",
  currency: "INR",
};
afterEach(() => {
  delete window.Razorpay;
});
it("only forwards the test callback for server verification", async () => {
  const send = vi.fn();
  window.Razorpay = class {
    constructor(
      readonly opts: ConstructorParameters<
        NonNullable<typeof window.Razorpay>
      >[0],
    ) {
      expect(opts.amount).toBe(1002);
      expect(opts.order_id).toBe("order_A");
    }
    open() {
      this.opts.handler({
        razorpay_order_id: "order_A",
        razorpay_payment_id: "pay_B",
        razorpay_signature: "signature",
      });
    }
  };
  await checkout(order, send);
  expect(send).toHaveBeenCalledExactlyOnceWith("payments/local/verification", {
    gatewayOrderId: "order_A",
    gatewayPaymentId: "pay_B",
    signature: "signature",
  });
});
it("rejects live and missing keys without loading provider code", async () => {
  for (const testKeyId of ["rzp_live_invalid", undefined])
    await expect(checkout({ ...order, testKeyId }, vi.fn())).rejects.toThrow();
  expect(document.querySelector("script[src*='razorpay']")).toBeNull();
});
it("keeps mock capture local", async () => {
  const send = vi.fn().mockResolvedValue("callback");
  await checkout(
    { ...order, testKeyId: undefined, gatewayOrderId: "order_mock_1" },
    send,
  );
  expect(send.mock.calls).toEqual([
    ["payments/local/mock-capture"],
    ["payments/local/verification", "callback"],
  ]);
});
