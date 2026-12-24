(() => {
  const filtersForm = document.getElementById("bill-filters");
  if (!filtersForm) {
    return;
  }

  const pageSize = 25;
  const businessDateZone = "Asia/Kolkata";
  const state = {
    page: 0,
    search: "",
    departmentCode: "",
    paymentStatus: "",
    dueStatus: "",
    sortColumn: "createdAt",
    sortDirection: "DESC",
    includeArchived: false,
    editing: null,
    submitting: false,
    paymentSubmitting: false,
    paymentBill: null,
    paymentIdempotencyKey: null,
    paymentKeyPayload: null,
    dialogReturnFocus: new Map(),
  };
  const mutatingBillIds = new Set();
  let listAbortController = null;
  let departmentAbortController = null;
  let searchTimer = null;
  const billsById = new Map();

  const elements = {
    search: document.getElementById("bill-search"),
    department: document.getElementById("department-filter"),
    paymentStatus: document.getElementById("payment-status-filter"),
    dueStatus: document.getElementById("due-status-filter"),
    sort: document.getElementById("bill-sort"),
    includeArchived: document.getElementById("include-archived"),
    sortDirection: document.getElementById("sort-direction"),
    rows: document.getElementById("bill-rows"),
    cards: document.getElementById("bill-cards"),
    results: document.getElementById("bill-results"),
    tableRegion: document.getElementById("bill-table-region"),
    error: document.getElementById("bill-error"),
    loading: document.getElementById("bill-loading"),
    empty: document.getElementById("bill-empty"),
    pagination: document.getElementById("bill-pagination"),
    pageSummary: document.getElementById("bill-page-summary"),
    previous: document.getElementById("previous-page"),
    next: document.getElementById("next-page"),
    formDialog: document.getElementById("bill-form-dialog"),
    detailsDialog: document.getElementById("bill-details-dialog"),
    form: document.getElementById("bill-form"),
    formTitle: document.getElementById("bill-form-title"),
    formError: document.getElementById("bill-form-error"),
    save: document.getElementById("save-bill"),
    billDoc: document.getElementById("bill-doc"),
    departmentInput: document.getElementById("bill-department"),
    docDate: document.getElementById("bill-doc-date"),
    dueDate: document.getElementById("bill-due-date"),
    amount: document.getElementById("bill-amount"),
    remarks: document.getElementById("bill-remarks"),
    details: document.getElementById("bill-details"),
    detailsTitle: document.getElementById("bill-details-title"),
    detailsActions: document.getElementById("bill-details-actions"),
    create: document.getElementById("create-bill"),
    paymentDialog: document.getElementById("bill-payment-dialog"),
    paymentForm: document.getElementById("bill-payment-form"),
    paymentSummary: document.getElementById("bill-payment-summary"),
    paymentAmount: document.getElementById("bill-payment-amount"),
    paymentDate: document.getElementById("bill-payment-date"),
    paymentReference: document.getElementById("bill-payment-reference"),
    paymentRemarks: document.getElementById("bill-payment-remarks"),
    paymentError: document.getElementById("bill-payment-error"),
    paymentSubmit: document.getElementById("submit-bill-payment"),
  };

  const csrfInput = document.querySelector('#logout-form input[name="_csrf"]');
  const csrfToken = csrfInput instanceof HTMLInputElement ? csrfInput.value : "";

  function apiUrl(path, query) {
    const url = new URL(path, window.location.origin);
    if (query) {
      url.search = query.toString();
    }
    return url.toString();
  }

  async function apiRequest(path, options = {}) {
    const headers = new Headers(options.headers || {});
    headers.set("Accept", "application/json");
    if (options.body !== undefined) {
      headers.set("Content-Type", "application/json");
      if (!csrfToken) {
        throw new Error("The security token is unavailable. Refresh the page and try again.");
      }
      headers.set("X-CSRF-TOKEN", csrfToken);
    }
    if (options.method && !["GET", "HEAD"].includes(options.method.toUpperCase())) {
      if (!csrfToken) {
        throw new Error("The security token is unavailable. Refresh the page and try again.");
      }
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
    if (response.status === 204) {
      return null;
    }
    return response.json();
  }

  function updateAddressBar() {
    const query = new URLSearchParams();
    if (state.page > 0) query.set("page", String(state.page));
    if (state.search) query.set("search", state.search);
    if (state.departmentCode) query.set("departmentCode", state.departmentCode);
    if (state.paymentStatus) query.set("paymentStatus", state.paymentStatus);
    if (state.dueStatus) query.set("dueStatus", state.dueStatus);
    if (state.sortColumn !== "createdAt") query.set("sortColumn", state.sortColumn);
    if (state.sortDirection !== "DESC") query.set("sortDirection", state.sortDirection);
    if (state.includeArchived) query.set("includeArchived", "true");
    const suffix = query.size ? `?${query.toString()}` : "";
    window.history.replaceState(null, "", `${window.location.pathname}${suffix}`);
  }

  function setLoading(isLoading) {
    elements.loading.hidden = !isLoading;
    elements.tableRegion.setAttribute("aria-busy", String(isLoading));
    elements.previous.disabled = isLoading || state.page === 0;
    elements.next.disabled = isLoading;
  }

  function showError(message, container = elements.error) {
    container.textContent = message;
    container.hidden = false;
  }

  function hideError(container = elements.error) {
    container.textContent = "";
    container.hidden = true;
  }

  function queryForList() {
    const query = new URLSearchParams({
      page: String(state.page),
      size: String(pageSize),
      sortColumn: state.sortColumn,
      sortDirection: state.sortDirection,
      includeArchived: String(state.includeArchived),
    });
    if (state.search) query.set("search", state.search);
    if (state.departmentCode) query.set("departmentCode", state.departmentCode);
    if (state.paymentStatus) query.set("paymentStatus", state.paymentStatus);
    if (state.dueStatus) query.set("dueStatus", state.dueStatus);
    return query;
  }

  async function loadBills() {
    listAbortController?.abort();
    listAbortController = new AbortController();
    const controller = listAbortController;
    updateAddressBar();
    hideError();
    setLoading(true);

    try {
      const page = await apiRequest(apiUrl("/api/bills", queryForList()), {
        signal: controller.signal,
      });
      if (controller.signal.aborted) return;
      const maxPage = Math.max(0, page.totalPages - 1);
      if (state.page > maxPage) {
        state.page = maxPage;
        await loadBills();
        return;
      }
      renderPage(page);
    } catch (error) {
      if (error.name !== "AbortError" && !controller.signal.aborted) {
        showError(error.message || "Bills could not be loaded.");
      }
    } finally {
      if (!controller.signal.aborted) {
        setLoading(false);
      }
    }
  }

  function renderPage(page) {
    billsById.clear();
    elements.rows.replaceChildren();
    elements.cards.replaceChildren();
    for (const bill of page.items) {
      billsById.set(String(bill.id), bill);
      elements.rows.append(createBillRow(bill));
      elements.cards.append(createBillCard(bill));
    }

    const hasBills = page.totalElements > 0;
    elements.results.hidden = !hasBills;
    elements.tableRegion.hidden = !hasBills;
    elements.empty.hidden = hasBills;
    elements.pagination.hidden = !hasBills;
    const first = hasBills ? page.pageNumber * page.pageSize + 1 : 0;
    const last = Math.min((page.pageNumber + 1) * page.pageSize, page.totalElements);
    elements.pageSummary.textContent = hasBills
      ? `Showing ${first}–${last} of ${page.totalElements} bills`
      : "No bills to paginate.";
    elements.previous.disabled = page.pageNumber === 0;
    elements.next.disabled = page.pageNumber + 1 >= page.totalPages;
  }

  function createBillRow(bill) {
    const row = document.createElement("tr");
    if (bill.archivedAt) row.classList.add("bill-archived-row");
    row.append(
      textCell(bill.billDoc),
      textCell(bill.departmentCode),
      textCell(formatDate(bill.docDate)),
      textCell(formatDate(bill.dueDate)),
      textCell(formatInr(bill.billAmount), "numeric"),
      textCell(formatInr(bill.amountPaid), "numeric"),
      textCell(formatInr(bill.outstandingAmount), "numeric"),
      badgeCell(bill.paymentStatus, paymentClass(bill.paymentStatus)),
      badgeCell(bill.dueStatus, dueClass(bill.dueStatus)),
      icdCell(bill),
      actionCell(bill),
    );
    return row;
  }

  function textCell(value, className = "") {
    const cell = document.createElement("td");
    if (className) cell.classList.add(...className.split(" "));
    cell.textContent = value ?? "—";
    return cell;
  }

  function badgeCell(value, className) {
    const cell = document.createElement("td");
    const badge = document.createElement("span");
    badge.className = `status-badge ${className}`;
    badge.textContent = displayStatus(value);
    cell.append(badge);
    return cell;
  }

  function icdCell(bill) {
    const cell = document.createElement("td");
    if (bill.icd === null || bill.icd === undefined) {
      cell.textContent = "—";
      cell.setAttribute("aria-label", "ICD not displayed for settled bills");
      return cell;
    }
    const badge = document.createElement("span");
    badge.className = `status-badge ${icdClass(bill.icd)}`;
    badge.textContent = String(bill.icd);
    cell.append(badge);
    return cell;
  }

  function actionCell(bill) {
    const cell = document.createElement("td");
    const actions = document.createElement("div");
    actions.className = "bill-row-actions";
    actions.append(actionButton("View details", "details", bill));
    if (bill.archivedAt) {
      actions.append(actionButton("Restore", "restore", bill));
    } else {
      actions.append(actionButton("Edit", "edit", bill));
      if (bill.paymentStatus !== "PAID") {
        actions.append(actionButton("Record payment", "record-payment", bill));
      }
      actions.append(actionButton("Archive", "archive", bill, true));
    }
    cell.append(actions);
    return cell;
  }

  function createBillCard(bill) {
    const card = document.createElement("article");
    card.className = `bill-card${bill.archivedAt ? " bill-archived-row" : ""}`;
    card.setAttribute("role", "listitem");

    const heading = document.createElement("div");
    heading.className = "bill-card-heading";
    const identity = document.createElement("div");
    identity.className = "bill-card-identity";
    const billDocument = document.createElement("h2");
    billDocument.className = "bill-card-document";
    billDocument.textContent = bill.billDoc;
    const department = document.createElement("p");
    department.className = "bill-card-department";
    department.textContent = `Department ${bill.departmentCode}`;
    identity.append(billDocument, department);
    heading.append(identity, badgeCell(bill.paymentStatus, paymentClass(bill.paymentStatus)).firstElementChild);
    card.append(heading);

    const outstanding = document.createElement("div");
    outstanding.className = "bill-card-outstanding";
    const outstandingLabel = document.createElement("span");
    outstandingLabel.textContent = "Outstanding";
    const outstandingValue = document.createElement("strong");
    outstandingValue.textContent = formatInr(bill.outstandingAmount);
    outstanding.append(outstandingLabel, outstandingValue);

    const facts = document.createElement("dl");
    facts.className = "bill-card-facts";
    appendCardFact(facts, "Due date", formatDate(bill.dueDate));
    const dueValue = document.createElement("span");
    dueValue.className = `status-badge ${dueClass(bill.dueStatus)}`;
    dueValue.textContent = displayStatus(bill.dueStatus);
    appendCardFact(facts, "Due status", dueValue);
    const icdValue = document.createElement("span");
    icdValue.className = bill.icd == null ? "status-badge icd-status--fully-paid" : `status-badge ${icdClass(bill.icd)}`;
    icdValue.textContent = bill.icd == null ? "Settled" : String(bill.icd);
    appendCardFact(facts, "ICD", icdValue);

    const actions = document.createElement("div");
    actions.className = "bill-row-actions bill-card-actions";
    actions.append(actionButton("View details", "details", bill));
    if (bill.archivedAt) {
      actions.append(actionButton("Restore", "restore", bill));
    } else {
      actions.append(actionButton("Edit", "edit", bill));
      if (bill.paymentStatus !== "PAID") {
        actions.append(actionButton("Record payment", "record-payment", bill));
      }
      actions.append(actionButton("Archive", "archive", bill, true));
    }
    card.append(outstanding, facts, actions);
    return card;
  }

  function appendCardFact(list, label, value) {
    const term = document.createElement("dt");
    term.textContent = label;
    const description = document.createElement("dd");
    if (value instanceof Node) {
      description.append(value);
    } else {
      description.textContent = value ?? "—";
    }
    list.append(term, description);
  }

  function actionButton(label, action, bill, isDanger = false) {
    const button = document.createElement("button");
    button.type = "button";
    button.className = `bill-row-action${isDanger ? " bill-row-action-danger" : ""}`;
    button.dataset.billAction = action;
    button.dataset.billId = String(bill.id);
    button.title = `${label}: ${bill.billDoc}`;
    button.setAttribute("aria-label", `${label} for bill ${bill.billDoc}`);
    const icon = document.createElement("img");
    icon.className = "icon";
    icon.alt = "";
    icon.setAttribute("aria-hidden", "true");
    icon.src = `/icons/${({
      details: "eye",
      edit: "pencil",
      archive: "archive",
      restore: "archive-restore",
      "record-payment": "indian-rupee",
    })[action]}.svg`;
    button.append(icon);
    return button;
  }

  function paymentClass(status) {
    if (status === "PAID") return "status-payment-paid";
    if (status === "PARTIALLY_PAID") return "status-payment-partial";
    return "status-payment-pending";
  }

  function dueClass(status) {
    if (status === "OVERDUE") return "status-payment-overdue";
    if (status === "SETTLED") return "status-payment-paid";
    if (status === "DUE_TODAY") return "status-payment-partial";
    return "status-payment-pending";
  }

  function icdClass(icd) {
    if (icd <= -15) return "icd-status--le-minus-15";
    if (icd <= -8) return "icd-status--minus-14-to-minus-8";
    if (icd <= -4) return "icd-status--minus-7-to-minus-4";
    if (icd <= -1) return "icd-status--minus-3-to-minus-1";
    if (icd === 0) return "icd-status--zero";
    return "icd-status--one-plus";
  }

  function displayStatus(status) {
    return ({
      UNPAID: "Unpaid",
      PARTIALLY_PAID: "Partially paid",
      PAID: "Paid",
      UPCOMING: "Upcoming",
      DUE_TODAY: "Due today",
      OVERDUE: "Overdue",
      SETTLED: "Settled",
    })[status] || status;
  }

  function formatDate(date) {
    if (!date) return "—";
    return new Intl.DateTimeFormat("en-IN", {
      dateStyle: "medium",
      timeZone: businessDateZone,
    }).format(new Date(`${date}T12:00:00+05:30`));
  }

  function formatInr(value) {
    const text = String(value ?? "0.00");
    const negative = text.startsWith("-");
    const [whole = "0", fraction = "00"] = (negative ? text.slice(1) : text).split(".");
    const grouped = new Intl.NumberFormat("en-IN").format(BigInt(whole));
    return `${negative ? "−" : ""}₹${grouped}.${fraction.padEnd(2, "0").slice(0, 2)}`;
  }

  async function loadDepartments() {
    departmentAbortController?.abort();
    departmentAbortController = new AbortController();
    try {
      const response = await apiRequest("/api/bills/departments", {
        signal: departmentAbortController.signal,
      });
      const selected = elements.department.value;
      elements.department.replaceChildren(new Option("All departments", ""));
      for (const code of response.departments) {
        const option = new Option(code, code);
        elements.department.add(option);
      }
      elements.department.value = selected;
    } catch (error) {
      if (error.name !== "AbortError") {
        showError(error.message || "Department filters could not be loaded.");
      }
    }
  }

  function syncStateFromControls() {
    state.search = elements.search.value.trim();
    state.departmentCode = elements.department.value;
    state.paymentStatus = elements.paymentStatus.value;
    state.dueStatus = elements.dueStatus.value;
    state.sortColumn = elements.sort.value;
    state.includeArchived = elements.includeArchived.checked;
  }

  function restoreStateFromLocation() {
    const query = new URLSearchParams(window.location.search);
    const page = Number.parseInt(query.get("page") || "0", 10);
    const paymentStatuses = new Set(["UNPAID", "PARTIALLY_PAID", "PAID"]);
    const dueStatuses = new Set(["UPCOMING", "DUE_TODAY", "OVERDUE", "SETTLED"]);
    const sortColumns = new Set(Array.from(elements.sort.options, (option) => option.value));

    state.page = Number.isSafeInteger(page) && page >= 0 ? Math.min(page, 4000) : 0;
    state.search = (query.get("search") || "").slice(0, 100);
    state.departmentCode = query.get("departmentCode") || "";
    state.paymentStatus = paymentStatuses.has(query.get("paymentStatus"))
      ? query.get("paymentStatus")
      : "";
    state.dueStatus = dueStatuses.has(query.get("dueStatus")) ? query.get("dueStatus") : "";
    state.sortColumn = sortColumns.has(query.get("sortColumn"))
      ? query.get("sortColumn")
      : "createdAt";
    state.sortDirection = query.get("sortDirection") === "ASC" ? "ASC" : "DESC";
    state.includeArchived = query.get("includeArchived") === "true";

    elements.search.value = state.search;
    elements.paymentStatus.value = state.paymentStatus;
    elements.dueStatus.value = state.dueStatus;
    elements.sort.value = state.sortColumn;
    elements.includeArchived.checked = state.includeArchived;
    elements.sortDirection.textContent = state.sortDirection === "DESC" ? "Newest first" : "Oldest first";
    elements.sortDirection.setAttribute("aria-label", `Sort ${state.sortDirection.toLowerCase()}`);
    elements.sortDirection.setAttribute("aria-pressed", String(state.sortDirection === "DESC"));
  }

  function setBillMutationBusy(billId, isBusy) {
    if (isBusy) {
      mutatingBillIds.add(billId);
    } else {
      mutatingBillIds.delete(billId);
    }
    document.querySelectorAll("[data-bill-id]").forEach((button) => {
      if (button.dataset.billId === billId) {
        button.disabled = isBusy;
      }
    });
  }

  function openCreateDialog() {
    state.editing = null;
    elements.form.reset();
    elements.billDoc.readOnly = false;
    elements.billDoc.disabled = false;
    elements.formTitle.textContent = "Create bill";
    elements.save.textContent = "Save bill";
    hideError(elements.formError);
    openDialog(elements.formDialog, elements.billDoc);
  }

  function openEditDialog(bill, returnFocus = document.activeElement) {
    state.editing = bill;
    elements.form.reset();
    elements.billDoc.value = bill.billDoc;
    elements.billDoc.readOnly = true;
    elements.billDoc.disabled = false;
    elements.departmentInput.value = bill.departmentCode;
    elements.docDate.value = bill.docDate;
    elements.dueDate.value = bill.dueDate;
    elements.amount.value = bill.billAmount;
    elements.remarks.value = bill.remarks || "";
    elements.formTitle.textContent = "Edit bill";
    elements.save.textContent = "Save changes";
    hideError(elements.formError);
    openDialog(elements.formDialog, elements.departmentInput, returnFocus);
  }

  function openDialog(dialog, initialFocus, returnFocus = document.activeElement) {
    state.dialogReturnFocus.set(dialog, returnFocus);
    dialog.showModal();
    initialFocus?.focus({ preventScroll: true });
  }

  function closeDialog(dialog) {
    if (dialog.open) dialog.close();
  }

  function restoreDialogFocus(dialog) {
    const returnFocus = state.dialogReturnFocus.get(dialog);
    state.dialogReturnFocus.delete(dialog);
    if (returnFocus === null) return;
    if (returnFocus instanceof HTMLElement && returnFocus.isConnected) {
      returnFocus.focus({ preventScroll: true });
    } else {
      elements.create.focus({ preventScroll: true });
    }
  }

  function appendDetail(label, value) {
    const term = document.createElement("dt");
    term.textContent = label;
    const description = document.createElement("dd");
    description.textContent = value ?? "—";
    elements.details.append(term, description);
  }

  function openDetailsDialog(bill) {
    elements.detailsTitle.textContent = `Bill ${bill.billDoc}`;
    elements.details.replaceChildren();
    appendDetail("Department", bill.departmentCode);
    appendDetail("Document date", formatDate(bill.docDate));
    appendDetail("Due date", formatDate(bill.dueDate));
    appendDetail("Bill amount", formatInr(bill.billAmount));
    appendDetail("Amount paid", formatInr(bill.amountPaid));
    appendDetail("Outstanding", formatInr(bill.outstandingAmount));
    appendDetail("Payment status", displayStatus(bill.paymentStatus));
    appendDetail("Due status", displayStatus(bill.dueStatus));
    appendDetail("ICD", bill.icd == null ? "Not displayed for settled bills" : String(bill.icd));
    appendDetail("Remarks", bill.remarks);
    appendDetail("Created", bill.createdAt);
    appendDetail("Last updated", bill.updatedAt);
    appendDetail("Archived", bill.archivedAt ? formatDateTime(bill.archivedAt) : "No");

    elements.detailsActions.replaceChildren();
    const paymentHistory = document.createElement("a");
    paymentHistory.className = "btn btn-secondary";
    paymentHistory.href = `/payments?billId=${encodeURIComponent(String(bill.id))}`;
    paymentHistory.textContent = "Payment history";
    elements.detailsActions.append(paymentHistory);
    if (bill.archivedAt) {
      elements.detailsActions.append(actionButton("Restore", "restore", bill));
    } else {
      if (bill.paymentStatus !== "PAID") {
        elements.detailsActions.append(actionButton("Record payment", "record-payment", bill));
      }
      elements.detailsActions.append(
        actionButton("Edit", "edit", bill),
        actionButton("Archive", "archive", bill, true),
      );
    }
    openDialog(elements.detailsDialog, elements.detailsDialog.querySelector("[data-close-dialog]"));
  }

  function businessDateToday() {
    return new Intl.DateTimeFormat("en-CA", {
      year: "numeric",
      month: "2-digit",
      day: "2-digit",
      timeZone: businessDateZone,
    }).format(new Date());
  }

  function openPaymentDialog(bill, returnFocus = document.activeElement) {
    state.paymentBill = bill;
    state.paymentIdempotencyKey = null;
    state.paymentKeyPayload = null;
    elements.paymentForm.reset();
    elements.paymentSummary.textContent =
      `Bill ${bill.billDoc} · Department ${bill.departmentCode} · Outstanding ${formatInr(bill.outstandingAmount)}`;
    elements.paymentAmount.value = bill.outstandingAmount;
    elements.paymentAmount.max = bill.outstandingAmount;
    elements.paymentDate.value = businessDateToday();
    hideError(elements.paymentError);
    openDialog(elements.paymentDialog, elements.paymentAmount, returnFocus);
  }

  async function submitBillPayment(event) {
    event.preventDefault();
    if (state.paymentSubmitting || !state.paymentBill || !elements.paymentForm.reportValidity()) return;
    state.paymentSubmitting = true;
    elements.paymentSubmit.disabled = true;
    hideError(elements.paymentError);
    const body = {
      billId: Number(state.paymentBill.id),
      amount: elements.paymentAmount.value.trim() || null,
      paymentDate: elements.paymentDate.value,
      referenceNumber: elements.paymentReference.value.trim() || null,
      remarks: elements.paymentRemarks.value.trim() || null,
    };
    const payload = JSON.stringify(body);
    if (state.paymentKeyPayload !== payload) {
      state.paymentKeyPayload = payload;
      state.paymentIdempotencyKey = crypto.randomUUID();
    }
    try {
      await apiRequest("/api/payments", {
        method: "POST",
        headers: { "Idempotency-Key": state.paymentIdempotencyKey },
        body: payload,
      });
      elements.paymentDialog.close();
      await loadBills();
    } catch (error) {
      showError(error.message || "The payment could not be recorded.", elements.paymentError);
    } finally {
      state.paymentSubmitting = false;
      elements.paymentSubmit.disabled = false;
    }
  }

  function formatDateTime(instant) {
    return new Intl.DateTimeFormat("en-IN", {
      dateStyle: "medium",
      timeStyle: "short",
      timeZone: businessDateZone,
    }).format(new Date(instant));
  }

  async function submitBill(event) {
    event.preventDefault();
    if (state.submitting || !elements.form.reportValidity()) return;
    state.submitting = true;
    elements.save.disabled = true;
    hideError(elements.formError);

    const bill = state.editing;
    const body = {
      departmentCode: elements.departmentInput.value,
      docDate: elements.docDate.value,
      dueDate: elements.dueDate.value,
      billAmount: elements.amount.value,
      remarks: elements.remarks.value || null,
    };

    try {
      if (bill) {
        body.expectedUpdatedAt = bill.updatedAt;
        await apiRequest(`/api/bills/${encodeURIComponent(bill.id)}`, {
          method: "PATCH",
          body: JSON.stringify(body),
        });
      } else {
        body.billDoc = elements.billDoc.value;
        await apiRequest("/api/bills", {
          method: "POST",
          body: JSON.stringify(body),
        });
      }
      elements.formDialog.close();
      await loadBills();
    } catch (error) {
      showError(error.message || "The bill could not be saved.", elements.formError);
    } finally {
      state.submitting = false;
      elements.save.disabled = false;
    }
  }

  async function archiveBill(bill) {
    const billId = String(bill.id);
    if (mutatingBillIds.has(billId) || !window.confirm(`Archive bill ${bill.billDoc}?`)) return;
    setBillMutationBusy(billId, true);
    try {
      await apiRequest(
        apiUrl(`/api/bills/${encodeURIComponent(bill.id)}`, new URLSearchParams({
          updatedAt: bill.updatedAt,
        })),
        { method: "DELETE" },
      );
      if (elements.detailsDialog.open) elements.detailsDialog.close();
      await loadBills();
    } catch (error) {
      showError(error.message || "The bill could not be archived.");
    } finally {
      setBillMutationBusy(billId, false);
    }
  }

  async function restoreBill(bill) {
    const billId = String(bill.id);
    if (mutatingBillIds.has(billId) || !window.confirm(`Restore bill ${bill.billDoc}?`)) return;
    setBillMutationBusy(billId, true);
    try {
      await apiRequest(`/api/bills/${encodeURIComponent(bill.id)}/restore`, {
        method: "POST",
        body: JSON.stringify({ expectedUpdatedAt: bill.updatedAt }),
      });
      if (elements.detailsDialog.open) elements.detailsDialog.close();
      await loadBills();
    } catch (error) {
      showError(error.message || "The bill could not be restored.");
    } finally {
      setBillMutationBusy(billId, false);
    }
  }

  elements.create.addEventListener("click", openCreateDialog);
  document.querySelector("[data-empty-create]").addEventListener("click", openCreateDialog);
  elements.form.addEventListener("submit", submitBill);
  elements.paymentForm.addEventListener("submit", submitBillPayment);
  filtersForm.addEventListener("submit", (event) => {
    event.preventDefault();
    window.clearTimeout(searchTimer);
    syncStateFromControls();
    state.page = 0;
    loadBills();
  });

  document.addEventListener("click", (event) => {
    if (!(event.target instanceof Element)) return;
    const closeButton = event.target.closest("[data-close-dialog]");
    if (closeButton) {
      closeButton.closest("dialog")?.close();
      return;
    }

    const actionButtonElement = event.target.closest("[data-bill-action]");
    if (actionButtonElement) {
      const bill = billsById.get(actionButtonElement.dataset.billId);
      if (!bill) return;
      const action = actionButtonElement.dataset.billAction;
      if (action === "details") openDetailsDialog(bill);
      if (action === "edit") {
        const fromDetails = elements.detailsDialog.open;
        if (fromDetails) {
          state.dialogReturnFocus.set(elements.detailsDialog, null);
          closeDialog(elements.detailsDialog);
        }
        openEditDialog(bill, fromDetails ? elements.create : document.activeElement);
      }
      if (action === "archive") archiveBill(bill);
      if (action === "restore") restoreBill(bill);
      if (action === "record-payment") {
        let returnFocus = actionButtonElement;
        if (elements.detailsDialog.open) {
          state.dialogReturnFocus.set(elements.detailsDialog, null);
          closeDialog(elements.detailsDialog);
          returnFocus = elements.create;
        }
        openPaymentDialog(bill, returnFocus);
      }
    }
  });

  elements.search.addEventListener("input", () => {
    window.clearTimeout(searchTimer);
    searchTimer = window.setTimeout(() => {
      syncStateFromControls();
      state.page = 0;
      loadBills();
    }, 300);
  });

  for (const control of [
    elements.department,
    elements.paymentStatus,
    elements.dueStatus,
    elements.sort,
    elements.includeArchived,
  ]) {
    control.addEventListener("change", () => {
      window.clearTimeout(searchTimer);
      syncStateFromControls();
      state.page = 0;
      loadBills();
    });
  }

  elements.sortDirection.addEventListener("click", () => {
    state.sortDirection = state.sortDirection === "DESC" ? "ASC" : "DESC";
    elements.sortDirection.textContent = state.sortDirection === "DESC" ? "Newest first" : "Oldest first";
    elements.sortDirection.setAttribute("aria-label", `Sort ${state.sortDirection.toLowerCase()}`);
    elements.sortDirection.setAttribute("aria-pressed", String(state.sortDirection === "DESC"));
    state.page = 0;
    loadBills();
  });

  elements.previous.addEventListener("click", () => {
    if (state.page > 0) {
      state.page--;
      loadBills();
    }
  });

  elements.next.addEventListener("click", () => {
    state.page++;
    loadBills();
  });

  for (const dialog of [elements.formDialog, elements.detailsDialog, elements.paymentDialog]) {
    dialog.addEventListener("close", () => restoreDialogFocus(dialog));
  }

  window.addEventListener("popstate", () => {
    window.clearTimeout(searchTimer);
    if (window.matchMedia("(max-width: 767px)").matches) {
      document.getElementById("bill-filter-disclosure").open = false;
    }
    restoreStateFromLocation();
    loadDepartments().then(() => {
      elements.department.value = state.departmentCode;
    });
    loadBills();
  });

  restoreStateFromLocation();
  loadDepartments().then(() => {
    elements.department.value = state.departmentCode;
  });
  loadBills();
})();
