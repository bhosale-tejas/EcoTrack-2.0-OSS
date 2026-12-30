// Empty Web Push is a wake-up only. Fetch private content only in the signed-in app.
self.addEventListener("push", (event) => {
  event.waitUntil(
    self.registration.showNotification("EcoTrack", {
      body: "Open your inbox to check for updates.",
      tag: "ecotrack-inbox",
    }),
  );
});
self.addEventListener("notificationclick", (event) => {
  event.notification.close();
  event.waitUntil(
    self.clients.openWindow(new URL("/", self.location.origin).href),
  );
});
