(() => {
  const recordForm = document.getElementById("payment-record-form");
  if (!recordForm) return;

  const pageSize = 25;
  const state = {
    page: 0,
    bill: null,
    submitting: false,
    loadingBill: false,
    voiding: false,
    voidPaymentId: null,
    dialogReturnFocus: null,
  };
  let listAbortController = null;
  let billAbortController = null;

  const elements = {
    billId: document.getElementById("payment-bill-id"),
    loadBill: document.getElementById("load-payment-bill"),
    billSummary: document.getElementById("payment-bill-summary"),
    amount: document.getElementById("payment-amount"),
    date: document.getElementById("payment-date"),
    reference: document.getElementById("payment-reference"),
    remarks: document.getElementById("payment-remarks"),
    submit: document.getElementById("submit-payment"),
    formError: document.getElementById("payment-form-error"),
    historyForm: document.getElementById("payment-history-filter"),
    historyBillId: document.getElementById("payment-history-bill-id"),
    includeVoided: document.getElementById("payment-include-voided"),
    rows: document.getElementById("payment-rows"),
    tableRegion: document.getElementById("payment-table-region"),
    error: document.getElementById("payment-error"),
    loading: document.getElementById("payment-loading"),
    empty: document.getElementById("payment-empty"),
    pagination: document.getElementById("payment-pagination"),
    pageSummary: document.getElementById("payment-page-summary"),
    previous: document.getElementById("payment-previous"),
    next: document.getElementById("payment-next"),
    voidDialog: document.getElementById("payment-void-dialog"),
    voidForm: document.getElementById("payment-void-form"),
    voidReason: document.getElementById("payment-void-reason"),
    voidError: document.getElementById("payment-void-error"),
    voidSubmit: document.getElementById("confirm-payment-void"),
  };

  const csrfInput = document.querySelector('#logout-form input[name="_csrf"]');
  const csrfToken = csrfInput instanceof HTMLInputElement ? csrfInput.value : "";

  async function apiRequest(path, options = {}) {
    const headers = new Headers(options.headers || {});
    headers.set("Accept", "application/json");
    if (options.body !== undefined) {
      headers.set("Content-Type", "application/json");
      if (!csrfToken) throw new Error("The security token is unavailable. Refresh the page and try again.");
      headers.set("X-CSRF-TOKEN", csrfToken);
    }
    if (options.method && !["GET", "HEAD"].includes(options.method.toUpperCase())) {
      if (!csrfToken) throw new Error("The security token is unavailable. Refresh the page and try again.");
      headers.set("X-CSRF-TOKEN", csrfToken);
    }
    const response = await fetch(path, {
      ...options,
      headers,
      credentials: "same-origin",
      cache: "no-store",
    });
    if (!response.ok) {
      let errorBody = null;
      try {
        errorBody = await response.json();
      } catch {
        errorBody = null;
      }
      throw new Error(errorBody?.message || "The request could not be completed.");
    }
    return response.json();
  }

  function showError(element, message) {
    element.textContent = message;
    element.hidden = false;
  }

  function hideError(element) {
    element.textContent = "";
    element.hidden = true;
  }

  function todayInBusinessZone() {
    return new Intl.DateTimeFormat("en-CA", {
      year: "numeric",
      month: "2-digit",
      day: "2-digit",
      timeZone: "Asia/Kolkata",
    }).format(new Date());
  }

  function formatDate(date) {
    if (!date) return "—";
    return new Intl.DateTimeFormat("en-IN", {
      dateStyle: "medium",
      timeZone: "Asia/Kolkata",
    }).format(new Date(`${date}T12:00:00+05:30`));
  }

  function formatDateTime(instant) {
    if (!instant) return "—";
    return new Intl.DateTimeFormat("en-IN", {
      dateStyle: "medium",
      timeStyle: "short",
      timeZone: "Asia/Kolkata",
    }).format(new Date(instant));
  }

  function formatInr(value) {
    const text = String(value ?? "0.00");
    const negative = text.startsWith("-");
    const [whole = "0", fraction = "00"] = (negative ? text.slice(1) : text).split(".");
    const grouped = new Intl.NumberFormat("en-IN").format(BigInt(whole));
    return `${negative ? "−" : ""}₹${grouped}.${fraction.padEnd(2, "0").slice(0, 2)}`;
  }

  async function loadBill() {
    const id = elements.billId.value.trim();
    if (!/^[1-9]\d*$/.test(id)) {
      showError(elements.formError, "Enter a valid bill ID.");
      return;
    }
    billAbortController?.abort();
    billAbortController = new AbortController();
    const controller = billAbortController;
    state.loadingBill = true;
    elements.loadBill.disabled = true;
    elements.submit.disabled = true;
    hideError(elements.formError);
    try {
      const bill = await apiRequest(`/api/bills/${encodeURIComponent(id)}`, { signal: controller.signal });
      if (controller.signal.aborted) return;
      state.bill = bill;
      if (bill.archivedAt || bill.paymentStatus === "PAID") {
        elements.billSummary.textContent = `Bill ${bill.billDoc} cannot receive a payment.`;
        state.bill = null;
        return;
      }
      elements.amount.value = bill.outstandingAmount;
      elements.amount.max = bill.outstandingAmount;
      elements.billSummary.textContent =
        `${bill.billDoc} · Department ${bill.departmentCode} · Outstanding ${formatInr(bill.outstandingAmount)}`;
      elements.submit.disabled = false;
    } catch (error) {
      if (error.name !== "AbortError" && !controller.signal.aborted) {
        state.bill = null;
        elements.billSummary.textContent = "Bill could not be loaded.";
        showError(elements.formError, error.message || "Bill could not be loaded.");
      }
    } finally {
      if (!controller.signal.aborted) {
        state.loadingBill = false;
        elements.loadBill.disabled = false;
      }
    }
  }

  function listUrl(page) {
    const query = new URLSearchParams({
      page: String(page),
      size: String(pageSize),
      includeVoided: String(elements.includeVoided.checked),
    });
    const billId = elements.historyBillId.value.trim();
    if (billId && /^[1-9]\d*$/.test(billId)) {
      return `/api/bills/${encodeURIComponent(billId)}/payments?${query.toString()}`;
    }
    if (billId) query.set("billId", billId);
    return `/api/payments?${query.toString()}`;
  }

  function updateAddressBar() {
    const query = new URLSearchParams();
    const billId = elements.historyBillId.value.trim();
    if (billId) query.set("billId", billId);
    if (!elements.includeVoided.checked) query.set("includeVoided", "false");
    if (state.page > 0) query.set("page", String(state.page));
    const suffix = query.size ? `?${query.toString()}` : "";
    window.history.replaceState(null, "", `${window.location.pathname}${suffix}`);
  }

  async function loadPayments() {
    listAbortController?.abort();
    listAbortController = new AbortController();
    const controller = listAbortController;
    updateAddressBar();
    hideError(elements.error);
    elements.loading.hidden = false;
    elements.tableRegion.setAttribute("aria-busy", "true");
    elements.previous.disabled = true;
    elements.next.disabled = true;
    try {
      const page = await apiRequest(listUrl(state.page), { signal: controller.signal });
      if (controller.signal.aborted) return;
      const maxPage = Math.max(0, page.totalPages - 1);
      if (state.page > maxPage) {
        state.page = maxPage;
        await loadPayments();
        return;
      }
      renderPayments(page);
    } catch (error) {
      if (error.name !== "AbortError" && !controller.signal.aborted) {
        showError(elements.error, error.message || "Payment history could not be loaded.");
      }
    } finally {
      if (!controller.signal.aborted) {
        elements.loading.hidden = true;
        elements.tableRegion.setAttribute("aria-busy", "false");
      }
    }
  }

  function renderPayments(page) {
    elements.rows.replaceChildren();
    for (const payment of page.items) {
      const row = document.createElement("tr");
      const cells = [
        formatDate(payment.paymentDate),
        payment.billDoc,
        payment.departmentCode,
        formatInr(payment.amount),
        payment.referenceNumber || "—",
        payment.voidedAt ? "Voided" : "Recorded",
        payment.voidedAt
          ? `${payment.voidReason} · ${formatDateTime(payment.voidedAt)}`
          : "—",
      ];
      for (const [index, value] of cells.entries()) {
        const cell = document.createElement("td");
        cell.textContent = value;
        if (index === 3) cell.classList.add("numeric");
        row.append(cell);
      }
      const actionCell = document.createElement("td");
      if (!payment.voidedAt) {
        const voidButton = document.createElement("button");
        voidButton.type = "button";
        voidButton.className = "btn btn-danger";
        voidButton.dataset.voidPayment = String(payment.id);
        voidButton.textContent = "Void";
        voidButton.setAttribute("aria-label", `Void payment for bill ${payment.billDoc}`);
        actionCell.append(voidButton);
      }
      row.append(actionCell);
      elements.rows.append(row);
    }
    const hasItems = page.totalElements > 0;
    elements.empty.hidden = hasItems;
    elements.tableRegion.hidden = !hasItems;
    elements.pagination.hidden = !hasItems;
    const first = hasItems ? page.pageNumber * page.pageSize + 1 : 0;
    const last = Math.min((page.pageNumber + 1) * page.pageSize, page.totalElements);
    elements.pageSummary.textContent = hasItems
      ? `Showing ${first}–${last} of ${page.totalElements} payments`
      : "No payments to paginate.";
    elements.previous.disabled = page.pageNumber === 0;
    elements.next.disabled = page.pageNumber + 1 >= page.totalPages;
  }

  function paymentPayload() {
    return {
      billId: Number(elements.billId.value),
      amount: elements.amount.value.trim() ? elements.amount.value.trim() : null,
      paymentDate: elements.date.value,
      referenceNumber: elements.reference.value.trim() || null,
      remarks: elements.remarks.value.trim() || null,
    };
  }

  function getIdempotencyKey(payloadText) {
    const storageKey = "payment-pending-idempotency";
    const stored = sessionStorage.getItem(storageKey);
    if (stored) {
      try {
        const parsed = JSON.parse(stored);
        if (parsed.payload === payloadText && parsed.key) return parsed.key;
      } catch {
        sessionStorage.removeItem(storageKey);
      }
    }
    const key = crypto.randomUUID();
    sessionStorage.setItem(storageKey, JSON.stringify({ payload: payloadText, key }));
    return key;
  }

  async function submitPayment(event) {
    event.preventDefault();
    if (state.submitting || !recordForm.reportValidity()) return;
    if (!state.bill || String(state.bill.id) !== elements.billId.value.trim()) {
      showError(elements.formError, "Load the bill details before recording a payment.");
      return;
    }
    state.submitting = true;
    elements.submit.disabled = true;
    hideError(elements.formError);
    const payload = paymentPayload();
    const payloadText = JSON.stringify(payload);
    const idempotencyKey = getIdempotencyKey(payloadText);
    try {
      await apiRequest("/api/payments", {
        method: "POST",
        headers: { "Idempotency-Key": idempotencyKey },
        body: payloadText,
      });
      sessionStorage.removeItem("payment-pending-idempotency");
      await loadPayments();
      await loadBill();
    } catch (error) {
      showError(elements.formError, error.message || "The payment could not be recorded.");
    } finally {
      state.submitting = false;
      elements.submit.disabled = !state.bill;
    }
  }

  function openVoidDialog(paymentId, returnFocus) {
    state.voidPaymentId = paymentId;
    state.dialogReturnFocus = returnFocus;
    elements.voidForm.reset();
    hideError(elements.voidError);
    elements.voidDialog.showModal();
    elements.voidReason.focus({ preventScroll: true });
  }

  async function voidPayment(event) {
    event.preventDefault();
    if (state.voiding || !elements.voidForm.reportValidity() || !state.voidPaymentId) return;
    state.voiding = true;
    elements.voidSubmit.disabled = true;
    hideError(elements.voidError);
    try {
      await apiRequest(`/api/payments/${encodeURIComponent(state.voidPaymentId)}/void`, {
        method: "POST",
        body: JSON.stringify({ reason: elements.voidReason.value }),
      });
      elements.voidDialog.close();
      await loadPayments();
      if (state.bill) await loadBill();
    } catch (error) {
      showError(elements.voidError, error.message || "The payment entry could not be voided.");
    } finally {
      state.voiding = false;
      elements.voidSubmit.disabled = false;
    }
  }

  elements.date.value = todayInBusinessZone();
  const parameters = new URLSearchParams(window.location.search);
  const initialBillId = parameters.get("billId");
  if (initialBillId && /^[1-9]\d*$/.test(initialBillId)) {
    elements.billId.value = initialBillId;
    elements.historyBillId.value = initialBillId;
    loadBill();
  }
  elements.includeVoided.checked = parameters.get("includeVoided") !== "false";
  state.page = Math.max(0, Number.parseInt(parameters.get("page") || "0", 10) || 0);

  elements.loadBill.addEventListener("click", loadBill);
  elements.billId.addEventListener("change", () => {
    if (state.bill && String(state.bill.id) !== elements.billId.value.trim()) {
      state.bill = null;
      elements.billSummary.textContent = "Load the selected bill before recording payment.";
      elements.submit.disabled = true;
    }
  });
  recordForm.addEventListener("submit", submitPayment);
  elements.historyForm.addEventListener("submit", (event) => {
    event.preventDefault();
    state.page = 0;
    loadPayments();
  });
  elements.previous.addEventListener("click", () => {
    if (state.page > 0) {
      state.page--;
      loadPayments();
    }
  });
  elements.next.addEventListener("click", () => {
    state.page++;
    loadPayments();
  });
  elements.rows.addEventListener("click", (event) => {
    if (!(event.target instanceof Element)) return;
    const button = event.target.closest("[data-void-payment]");
    if (button) openVoidDialog(button.dataset.voidPayment, button);
  });
  elements.voidForm.addEventListener("submit", voidPayment);
  document.addEventListener("click", (event) => {
    if (!(event.target instanceof Element)) return;
    const closeButton = event.target.closest("[data-close-payment-dialog]");
    if (closeButton) elements.voidDialog.close();
  });
  elements.voidDialog.addEventListener("close", () => {
    if (state.dialogReturnFocus instanceof HTMLElement && state.dialogReturnFocus.isConnected) {
      state.dialogReturnFocus.focus({ preventScroll: true });
    }
    state.dialogReturnFocus = null;
    state.voidPaymentId = null;
  });

  loadPayments();
})();
