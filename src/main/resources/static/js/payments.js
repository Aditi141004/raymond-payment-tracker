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

  let historySearchAbortController = null;

  const elements = {
    billSearch: document.getElementById("payment-bill-search"),
    create: document.getElementById("create-payment"),
    recordDialog: document.getElementById("payment-record-dialog"),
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
    historySearch: document.getElementById("payment-history-search"),
    historySearchButton: document.getElementById("search-payment-history-bills"),
    historySearchStatus: document.getElementById("payment-history-search-status"),
    results: document.getElementById("payment-results"),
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

  function clearLoadedBill() {
    billAbortController?.abort();
    billAbortController = null;

    state.bill = null;
    state.loadingBill = false;

    elements.loadBill.disabled = false;
    elements.submit.disabled = true;

    elements.amount.value = "";
    elements.amount.max = "99999999999999999.99";

    hideError(elements.formError);
  }

  function resetBillOptions() {
    clearLoadedBill();

    elements.billId.replaceChildren(
      new Option("Select a bill", "")
    );

    elements.billId.disabled = true;
    elements.billSummary.textContent =
      "Search for a Bill Doc.";
  }

  async function searchBills() {
    if (state.submitting) return;

    const search = elements.billSearch.value.trim();

    resetBillOptions();

    const controller = new AbortController();
    billAbortController = controller;

    state.loadingBill = true;
    elements.loadBill.disabled = true;
    elements.billSummary.textContent = "Searching bills...";

    try {
      const statuses = ["UNPAID", "PARTIALLY_PAID"];

      const pages = await Promise.all(
        statuses.map(paymentStatus => {
          const query = new URLSearchParams({
            search,
            paymentStatus,
            includeArchived: "false",
            page: "0",
            size: "25",
            sortColumn: "billDoc",
            sortDirection: "ASC"
          });

          return apiRequest(`/api/bills?${query.toString()}`, {
            signal: controller.signal
          });
        })
      );

      if (controller.signal.aborted) return;

      const uniqueBills = new Map();

      for (const page of pages) {
        for (const bill of page.items) {
          uniqueBills.set(String(bill.id), bill);
        }
      }

      const bills = Array.from(uniqueBills.values())
        .sort((a, b) => a.billDoc.localeCompare(b.billDoc));

      for (const bill of bills) {
        elements.billId.add(new Option(
          `${bill.billDoc} — ${bill.departmentCode} — ${formatInr(bill.outstandingAmount)}`,
          String(bill.id)
        ));
      }

      elements.billId.disabled = bills.length === 0;

      if (bills.length === 0) {
        elements.billSummary.textContent =
          "No eligible outstanding bills found.";
      } else if (pages.some(page => page.totalPages > 1)) {
        elements.billSummary.textContent =
          "Select a bill, or refine your search for more precise results.";
      } else {
        elements.billSummary.textContent =
          "Select the bill you want to pay.";
      }

    } catch (error) {
      if (!controller.signal.aborted) {
        elements.billSummary.textContent =
          "Bill search could not be completed.";

        showError(elements.formError, error.message);
      }
    } finally {
      if (!controller.signal.aborted) {
        state.loadingBill = false;
        elements.loadBill.disabled = false;
      }
    }
  }

  async function loadBill() {
    if (state.submitting) return;

    clearLoadedBill();

    const id = elements.billId.value.trim();

    if (!/^[1-9]\d*$/.test(id)) {
      elements.billSummary.textContent =
        "Select a bill before recording payment.";
      return;
    }

    const controller = new AbortController();
    billAbortController = controller;

    state.loadingBill = true;
    elements.loadBill.disabled = true;
    elements.billSummary.textContent =
      "Loading selected bill...";

    try {
      const bill = await apiRequest(
        `/api/bills/${encodeURIComponent(id)}`,
        { signal: controller.signal }
      );

      if (controller.signal.aborted) return;

      if (
        bill.archivedAt ||
        !["UNPAID", "PARTIALLY_PAID"].includes(bill.paymentStatus)
      ) {
        elements.billSummary.textContent =
          `Bill ${bill.billDoc} cannot receive a payment.`;

        return;
      }

      state.bill = bill;

      elements.amount.value = bill.outstandingAmount;
      elements.amount.max = bill.outstandingAmount;

      elements.billId.selectedOptions[0].textContent =
        `${bill.billDoc} — ${bill.departmentCode} — ${formatInr(bill.outstandingAmount)}`;

      if (!elements.billSearch.value) {
        elements.billSearch.value = bill.billDoc;
      }

      elements.billSummary.textContent =
        `${bill.billDoc} · Department ${bill.departmentCode} · Outstanding ${formatInr(bill.outstandingAmount)}`;

      elements.submit.disabled = false;

    } catch (error) {
      if (!controller.signal.aborted) {
        state.bill = null;

        elements.billSummary.textContent =
          "Bill could not be loaded.";

        showError(elements.formError, error.message);
      }
    } finally {
      if (!controller.signal.aborted) {
        state.loadingBill = false;
        elements.loadBill.disabled = false;
      }
    }
  }

  async function searchPaymentHistoryBills() {
    historySearchAbortController?.abort();

    const search = elements.historySearch.value.trim();

    if (!search) {
      elements.historyBillId.replaceChildren(
        new Option("All bills", "")
      );

      elements.historySearchStatus.textContent = "";
      elements.historySearchButton.disabled = false;

      state.page = 0;
      await loadPayments();
      return;
    }

    const controller = new AbortController();
    historySearchAbortController = controller;

    elements.historySearchButton.disabled = true;
    elements.historySearchStatus.textContent =
      "Searching bills...";

    try {
      const query = new URLSearchParams({
        search,
        includeArchived: "true",
        page: "0",
        size: "25",
        sortColumn: "billDoc",
        sortDirection: "ASC"
      });

      const page = await apiRequest(
        `/api/bills?${query.toString()}`,
        { signal: controller.signal }
      );

      if (controller.signal.aborted) return;

      const selectedId = elements.historyBillId.value;
      const selectedLabel =
        elements.historyBillId.selectedOptions[0]?.textContent;

      elements.historyBillId.replaceChildren(
        new Option("All bills", "")
      );

      for (const bill of page.items) {
        elements.historyBillId.add(new Option(
          `${bill.billDoc} — ${bill.departmentCode}`,
          String(bill.id)
        ));
      }

      const selectionExists = Array.from(
        elements.historyBillId.options
      ).some(option => option.value === selectedId);

      if (selectedId && !selectionExists) {
        elements.historyBillId.add(
          new Option(selectedLabel, selectedId)
        );
      }

      elements.historyBillId.value = selectedId;

      if (page.items.length === 0) {
        elements.historySearchStatus.textContent =
          "No matching bills found.";
      } else if (page.totalPages > 1) {
        elements.historySearchStatus.textContent =
          "Select a bill or refine your search.";
      } else {
        elements.historySearchStatus.textContent =
          "Select a bill to view its payment history.";
      }

    } catch (error) {
      if (!controller.signal.aborted) {
        elements.historySearchStatus.textContent =
          "Bill search failed.";

        window.showToast?.("error", error.message);
      }
    } finally {
      if (!controller.signal.aborted) {
        elements.historySearchButton.disabled = false;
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
        elements.rows.replaceChildren();
        elements.results.hidden = true;
        elements.pagination.hidden = true;
        elements.empty.hidden = true;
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
    elements.results.hidden = !hasItems;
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

    if (
      state.submitting ||
      state.loadingBill ||
      !recordForm.reportValidity()
    ) {
      return;
    }

    if (
      !state.bill ||
      String(state.bill.id) !== elements.billId.value.trim()
    ) {
      showError(
        elements.formError,
        "Load the bill details before recording a payment."
      );
      return;
    }

    state.submitting = true;
    hideError(elements.formError);

    const controls =
      Array.from(recordForm.querySelectorAll(
        "input, textarea, select, button"
      ));

    const previousDisabledStates =
      controls.map(control => control.disabled);

    controls.forEach(control => {
      control.disabled = true;
    });

    elements.submit.textContent = "Recording...";

    let recorded = false;

    try {
      const payload = paymentPayload();
      const payloadText = JSON.stringify(payload);
      const idempotencyKey = getIdempotencyKey(payloadText);

      await apiRequest("/api/payments", {
        method: "POST",
        headers: {
          "Idempotency-Key": idempotencyKey
        },
        body: payloadText
      });

      recorded = true;

      sessionStorage.removeItem(
        "payment-pending-idempotency"
      );

    } catch (error) {
      if (!recorded) {
        showError(
          elements.formError,
          error.message || "The payment could not be recorded."
        );
      }
    } finally {
      state.submitting = false;

      controls.forEach((control, index) => {
        control.disabled = previousDisabledStates[index];
      });

      elements.submit.textContent = "Record payment";
    }

    if (recorded) {
      recordForm.reset();
      resetBillOptions();

      elements.date.value = todayInBusinessZone();
      elements.recordDialog.close();

      window.showToast?.(
        "success",
        "Payment recorded successfully."
      );

      await loadPayments();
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
    elements.billId.add(
      new Option("Loading bill...", initialBillId, true, true)
    );

    elements.billId.disabled = false;
    const historyOption = new Option(
      "Selected bill", initialBillId, true, true
    );

    elements.historyBillId.add(historyOption);

    apiRequest(`/api/bills/${encodeURIComponent(initialBillId)}`)
      .then(bill => {
        historyOption.textContent =
          `${bill.billDoc} — ${bill.departmentCode}`;
      })
      .catch(() => {
        historyOption.textContent = "Selected bill";
      });

    loadBill();
  }
  elements.includeVoided.checked = parameters.get("includeVoided") !== "false";
  state.page = Math.max(0, Number.parseInt(parameters.get("page") || "0", 10) || 0);

  elements.create.addEventListener("click", () => {
    elements.recordDialog.showModal();

    if (!state.bill && !state.loadingBill) {
      searchBills();
    }
  });

  elements.recordDialog
    .querySelectorAll("[data-close-record-dialog]")
    .forEach(button => {
      button.addEventListener("click", () => {
        if (!state.submitting) {
          elements.recordDialog.close();
        }
      });
    });

  elements.recordDialog.addEventListener("cancel", (event) => {
    if (state.submitting) {
      event.preventDefault();
    }
  });

  elements.recordDialog.addEventListener("close", () => {
    elements.create.focus({ preventScroll: true });
  });

  elements.loadBill.addEventListener("click", searchBills);

  elements.billSearch.addEventListener("input", () => {
    resetBillOptions();

    if (!elements.billSearch.value.trim()) {
      searchBills();
    }
  });

  elements.billSearch.addEventListener("keydown", event => {
    if (event.key === "Enter") {
      event.preventDefault();
      searchBills();
    }
  });

  elements.billId.addEventListener("change", loadBill);
  recordForm.addEventListener("submit", submitPayment);
  elements.historyForm.addEventListener("submit", event => {
    event.preventDefault();
    searchPaymentHistoryBills();
  });

  elements.historySearch.addEventListener("input", () => {
    historySearchAbortController?.abort();
    elements.historySearchButton.disabled = false;
    elements.historySearchStatus.textContent = "";
  });

  elements.historyBillId.addEventListener("change", () => {
    state.page = 0;
    loadPayments();
  });

  elements.includeVoided.addEventListener("change", () => {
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
