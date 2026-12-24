(() => {
  "use strict";

  const form = document.getElementById("dashboard-filter");

  if (!form) {
    return;
  }

  const dateBasis = document.getElementById("dashboard-date-basis");
  const from = document.getElementById("dashboard-from");
  const to = document.getElementById("dashboard-to");
  const reset = document.getElementById("dashboard-reset");
  const status = document.getElementById("dashboard-filter-status");

  let activeRequest = null;

  async function loadDashboard() {
    activeRequest?.abort();
    activeRequest = null;

    const currentResults =
      document.getElementById("dashboard-results");

    if (from.value && to.value && from.value > to.value) {
      currentResults?.removeAttribute("aria-busy");

      status.textContent =
        "From date cannot be after the to date.";

      window.showToast?.("error", status.textContent);
      return;
    }

    const controller = new AbortController();
    activeRequest = controller;

    const params = new URLSearchParams();

    params.set("dateBasis", dateBasis.value);

    if (from.value) {
      params.set("from", from.value);
    }

    if (to.value) {
      params.set("to", to.value);
    }

    const url = new URL(
      form.dataset.resultsUrl,
      window.location.href
    );

    url.search = params.toString();

    currentResults?.setAttribute("aria-busy", "true");
    status.textContent = "Updating dashboard...";

    try {
      const response = await fetch(url, {
        method: "GET",
        credentials: "same-origin",
        cache: "no-store",
        headers: {
          "Accept": "text/html"
        },
        signal: controller.signal
      });

      if (activeRequest !== controller) {
        return;
      }

      if (response.status === 401 || response.redirected) {
        currentResults?.replaceChildren();
        window.location.assign(form.dataset.loginUrl);
        return;
      }

      if (response.status === 403) {
        currentResults?.replaceChildren();
        throw new Error("You are not authorized to view the dashboard.");
      }

      if (!response.ok) {
        throw new Error("Unable to update the dashboard.");
      }

      const html = await response.text();

      if (activeRequest !== controller) {
        return;
      }

      const documentFragment = new DOMParser()
        .parseFromString(html, "text/html");

      const newResults = documentFragment
        .getElementById("dashboard-results");

      if (!newResults || !currentResults) {
        throw new Error("Invalid dashboard response.");
      }

      currentResults.replaceWith(
        document.importNode(newResults, true)
      );

      const pageUrl = new URL(form.action);

      if (from.value || to.value ||
          dateBasis.value !== "DOCUMENT_DATE") {
        pageUrl.search = params.toString();
      }

      window.history.replaceState(null, "", pageUrl);

      status.textContent = "Dashboard updated.";

    } catch (error) {
      if (error.name === "AbortError" ||
          activeRequest !== controller) {
        return;
      }

      status.textContent = error.message;
      window.showToast?.("error", error.message);

    } finally {
      if (activeRequest === controller) {
        document.getElementById("dashboard-results")
          ?.removeAttribute("aria-busy");

        activeRequest = null;
      }
    }
  }

  form.addEventListener("submit", (event) => {
    event.preventDefault();
    loadDashboard();
  });

  reset.addEventListener("click", (event) => {
    event.preventDefault();

    dateBasis.value = "DOCUMENT_DATE";
    from.value = "";
    to.value = "";

    loadDashboard();
  });

})();