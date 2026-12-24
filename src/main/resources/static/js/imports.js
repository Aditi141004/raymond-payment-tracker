(() => {
  const form = document.getElementById("import-upload-form");
  if (!form) return;

  const configuredPageSize = Number(document.getElementById("imports-page")?.dataset.maxPreviewPageSize);
  const pageSize = Math.max(1, Math.min(50, Number.isFinite(configuredPageSize) ? configuredPageSize : 50));
  const historyPageSize = Math.min(25, pageSize);
  const state = {
    worksheets: [],
    selectedImportId: null,
    historyPage: 0,
    historyPages: 0,
    rowPage: 0,
    rowPages: 0,
    currentHasIssues: false,
    busy: false,
    inspecting: false,
  };
  const controllers = { history: null, details: null, inspect: null };
  const csrfInput = document.querySelector('#logout-form input[name="_csrf"]');
  const csrfToken = csrfInput instanceof HTMLInputElement ? csrfInput.value : "";
  const elements = {
    create: document.getElementById("create-import"),
    uploadDialog: document.getElementById("import-upload-dialog"),
    uploadMessage: document.getElementById("import-upload-message"),
    uploadError: document.getElementById("import-upload-error"),
    file: document.getElementById("import-file"),
    department: document.getElementById("import-department"),
    inspect: document.getElementById("inspect-workbook"),
    inspection: document.getElementById("import-inspection"),
    worksheet: document.getElementById("import-worksheet"),
    headerRow: document.getElementById("import-header-row"),
    columns: [
      document.getElementById("import-bill-doc-column"),
      document.getElementById("import-doc-date-column"),
      document.getElementById("import-due-date-column"),
      document.getElementById("import-amount-column"),
    ],
    stage: document.getElementById("stage-workbook"),
    message: document.getElementById("import-message"),
    error: document.getElementById("import-error"),
    history: document.getElementById("import-history"),
    historyPrevious: document.getElementById("history-previous"),
    historyNext: document.getElementById("history-next"),
    detailSection: document.getElementById("import-detail-section"),
    detailSummary: document.getElementById("import-detail-summary"),
    rowEntries: document.getElementById("import-row-entries"),
    rowPageSummary: document.getElementById("import-page-summary"),
    rowsPrevious: document.getElementById("import-rows-previous"),
    rowsNext: document.getElementById("import-rows-next"),
    acknowledgementLabel: document.getElementById("import-acknowledgement-label"),
    acknowledgement: document.getElementById("import-acknowledgement"),
    confirm: document.getElementById("confirm-import"),
    cancel: document.getElementById("cancel-import"),
  };

  async function request(url, options = {}, signal) {
    const headers = new Headers(options.headers || {});
    headers.set("Accept", "application/json");
    if (options.method && !["GET", "HEAD"].includes(options.method.toUpperCase())) {
      if (!csrfToken) throw new Error("The security token is unavailable. Refresh the page and try again.");
      headers.set("X-CSRF-TOKEN", csrfToken);
    }
    const response = await fetch(url, {
      ...options,
      headers,
      signal,
      credentials: "same-origin",
      cache: "no-store",
    });
    if (!response.ok) {
      let payload = null;
      try {
        payload = await response.json();
      } catch {
        payload = null;
      }
      const error = new Error(payload?.message || "The request could not be completed.");
      error.code = payload?.code;
      throw error;
    }
    return response.json();
  }

  function feedbackElements(area) {
    if (area === "upload") {
      return {
        error: elements.uploadError,
        message: elements.uploadMessage
      };
    }

    return {
      error: elements.error,
      message: elements.message
    };
  }

  function showError(message, area = "page") {
    const feedback = feedbackElements(area);

    feedback.error.textContent = message;
    feedback.error.hidden = false;
    feedback.message.hidden = true;
  }

  function showMessage(message, area = "page") {
    const feedback = feedbackElements(area);

    feedback.message.textContent = message;
    feedback.message.hidden = false;
    feedback.error.hidden = true;
  }

  function clearMessages(area = "page") {
    const feedback = feedbackElements(area);

    feedback.message.textContent = "";
    feedback.message.hidden = true;
    feedback.error.textContent = "";
    feedback.error.hidden = true;
  }

  function appendOption(select, value, label) {
    const option = document.createElement("option");
    option.value = value;
    option.textContent = label;
    select.append(option);
  }

  function currentWorksheet() {
    return state.worksheets.find((worksheet) => worksheet.name === elements.worksheet.value);
  }

  function currentHeader() {
    return currentWorksheet()?.headerRows.find(
      (header) => String(header.rowNumber) === elements.headerRow.value,
    );
  }

  function populateHeaderRows() {
    elements.headerRow.replaceChildren();
    const worksheet = currentWorksheet();
    for (const header of worksheet?.headerRows || []) {
      appendOption(elements.headerRow, String(header.rowNumber), `Row ${header.rowNumber}`);
    }
    updateColumnChoices();
  }

  function updateColumnChoices() {
    const header = currentHeader();
    const fields = ["billDocColumn", "docDateColumn", "dueDateColumn", "billAmountColumn"];
    elements.columns.forEach((select, fieldIndex) => {
      const suggestedValue = header?.suggestedMapping?.[fields[fieldIndex]];
      select.replaceChildren();
      appendOption(select, "", "Choose a column");
      for (let index = 0; index < (header?.columns.length || 0); index += 1) {
        const label = header.columns[index] || `Column ${index + 1}`;
        appendOption(select, String(index), `${String.fromCharCode(65 + (index % 26))}${index >= 26 ? ` (${index + 1})` : ""} — ${label}`);
      }
      if (suggestedValue !== null && suggestedValue !== undefined) {
        select.value = String(suggestedValue);
      }
    });
    updateStageAvailability();
  }

  function updateStageAvailability() {
    const selected = elements.columns.map((select) => select.value);
    elements.stage.disabled = state.busy || state.inspecting
      || !elements.file.files?.length
      || !elements.department.value.trim()
      || !elements.worksheet.value
      || !elements.headerRow.value
      || selected.some((value) => value === "")
      || new Set(selected).size !== selected.length;
  }

  async function inspectWorkbook() {
    if (state.busy || state.inspecting) return;

    clearMessages("upload");

    if (!form.reportValidity()) return;

    controllers.inspect?.abort();
    controllers.inspect = new AbortController();

    const controller = controllers.inspect;

    const data = new FormData();
    data.append("file", elements.file.files[0]);

    state.inspecting = true;
    state.worksheets = [];

    elements.inspection.hidden = true;
    elements.inspect.disabled = true;
    elements.file.disabled = true;
    elements.inspect.textContent = "Inspecting...";

    updateStageAvailability();

    try {
      const response = await request(
        "/api/excel-imports/inspect",
        { method: "POST", body: data },
        controller.signal
      );

      if (controller.signal.aborted) return;

      state.worksheets = response.worksheets || [];
      elements.worksheet.replaceChildren();

      for (const worksheet of state.worksheets) {
        appendOption(
          elements.worksheet,
          worksheet.name,
          worksheet.name
        );
      }

      elements.inspection.hidden =
        state.worksheets.length === 0;

      if (state.worksheets.length > 0) {
        populateHeaderRows();

        showMessage(
          "Review the worksheet, header row and column mapping.",
          "upload"
        );
      } else {
        showError(
          "No worksheets were found in this workbook.",
          "upload"
        );
      }

    } catch (error) {
      if (!controller.signal.aborted) {
        showError(error.message, "upload");
      }
    } finally {
      state.inspecting = false;

      elements.inspect.disabled = false;
      elements.file.disabled = false;
      elements.inspect.textContent = "Inspect workbook";

      updateStageAvailability();
    }
  }

  function makeCell(value) {
    const cell = document.createElement("td");
    cell.textContent = value === null || value === undefined ? "—" : String(value);
    return cell;
  }

  function renderHistory(data) {
    elements.history.replaceChildren();
    state.historyPage = data.page;
    state.historyPages = data.totalPages;
    if (!data.imports.length) {
      const empty = document.createElement("p");
      empty.className = "section-hint";
      empty.textContent = "No imports yet.";
      elements.history.append(empty);
    }
    for (const item of data.imports) {
      const button = document.createElement("button");
      button.type = "button";
      button.className = "more-menu-item";
      button.setAttribute("aria-current", String(item.id === state.selectedImportId));
      const name = document.createElement("strong");
      name.textContent = `${item.originalFilename} · ${item.departmentCode}`;
      const metadata = document.createElement("span");
      const created = new Date(item.createdAt).toLocaleString();
      metadata.textContent = `${item.status} · ${item.totalRows} rows · ${created}`;
      button.append(name, metadata);
      button.addEventListener("click", () => loadDetails(item.id, 0));
      elements.history.append(button);
    }
    elements.historyPrevious.disabled = state.historyPage <= 0;
    elements.historyNext.disabled = state.historyPage + 1 >= state.historyPages;
  }

  async function loadHistory(page = 0) {
    if (controllers.history) controllers.history.abort();
    controllers.history = new AbortController();
    try {
      const data = await request(
        `/api/excel-imports?page=${page}&size=${historyPageSize}`,
        {},
        controllers.history.signal,
      );
      renderHistory(data);
    } catch (error) {
      if (error.name !== "AbortError") showError(error.message);
    }
  }

  function issueCount(summary) {
    const counts = summary.rowCounts || {};
    return (counts.INVALID || 0) + (counts.DUPLICATE || 0) + (counts.CONFLICT || 0);
  }

  function renderDetails(data) {
    const summary = data.excelImport;
    state.selectedImportId = summary.id;
    state.rowPage = data.page;
    state.rowPages = data.totalPages;
    const counts = Object.entries(summary.rowCounts || {})
      .map(([status, count]) => `${status.toLowerCase()}: ${count}`)
      .join(" · ");
    elements.detailSummary.textContent =
      `${summary.originalFilename} · ${summary.departmentCode} · ${summary.status} · ${counts}`;
    elements.rowEntries.replaceChildren();
    for (const row of data.rows) {
      const tr = document.createElement("tr");
      tr.append(
        makeCell(row.rowNumber),
        makeCell(row.sourceBillDoc),
        makeCell(row.docDate),
        makeCell(row.dueDate),
        makeCell(row.billAmount),
        makeCell(row.status),
        makeCell(row.errorMessage),
      );
      elements.rowEntries.append(tr);
    }
    const hasIssues = issueCount(summary) > 0;
    state.currentHasIssues = hasIssues;
    const canConfirm = summary.status === "STAGED";
    elements.acknowledgementLabel.hidden = !canConfirm || !hasIssues;
    elements.acknowledgement.checked = false;
    elements.confirm.hidden = !canConfirm;
    elements.confirm.disabled = hasIssues;
    elements.cancel.hidden = !canConfirm;
    elements.rowsPrevious.disabled = data.page <= 0;
    elements.rowsNext.disabled = data.page + 1 >= data.totalPages;
    elements.rowPageSummary.textContent =
      `${data.totalElements} rows · page ${data.totalPages ? data.page + 1 : 0} of ${data.totalPages}`;
    elements.detailSection.hidden = false;
  }

  async function loadDetails(importId, page = 0) {
    if (controllers.details) controllers.details.abort();
    controllers.details = new AbortController();
    try {
      const data = await request(
        `/api/excel-imports/${importId}?page=${page}&size=${pageSize}`,
        {},
        controllers.details.signal,
      );
      renderDetails(data);
    } catch (error) {
      if (error.name !== "AbortError") showError(error.message);
    }
  }

  async function stageWorkbook() {
    if (state.busy || state.inspecting) return;

    clearMessages("upload");

    if (!form.reportValidity() || elements.stage.disabled) {
      return;
    }

    const file = elements.file.files?.[0];

    if (!file) {
      showError("Choose an .xlsx workbook first.", "upload");
      return;
    }

    const data = new FormData();

    data.append("file", file);
    data.append("departmentCode", elements.department.value);
    data.append("worksheetName", elements.worksheet.value);
    data.append("headerRow", elements.headerRow.value);
    data.append("billDocColumn", elements.columns[0].value);
    data.append("docDateColumn", elements.columns[1].value);
    data.append("dueDateColumn", elements.columns[2].value);
    data.append("billAmountColumn", elements.columns[3].value);

    const controls = Array.from(
      form.querySelectorAll("input, select, button")
    );

    const previousDisabledStates =
      controls.map(control => control.disabled);

    state.busy = true;

    controls.forEach(control => {
      control.disabled = true;
    });

    elements.stage.textContent = "Staging...";

    try {
      const details = await request(
        "/api/excel-imports",
        { method: "POST", body: data }
      );

      renderDetails(details);

      form.reset();
      state.worksheets = [];

      elements.inspection.hidden = true;
      elements.worksheet.replaceChildren();
      elements.headerRow.replaceChildren();

      elements.columns.forEach(select => {
        select.replaceChildren();
      });

      clearMessages("upload");
      elements.uploadDialog.close();

      showMessage(
        "Workbook staged for review. No bills are written until confirmation."
      );

      window.showToast?.(
        "success",
        "Workbook staged successfully."
      );

      elements.detailSection.scrollIntoView({
        block: "start"
      });

      document.getElementById("import-detail-title")
        .focus({ preventScroll: true });

      await loadHistory(0);

    } catch (error) {
      showError(error.message, "upload");
    } finally {
      state.busy = false;

      controls.forEach((control, index) => {
        control.disabled = previousDisabledStates[index];
      });

      elements.stage.textContent = "Stage for review";

      updateStageAvailability();
    }
  }

  async function mutateImport(action) {
    if (state.busy || state.selectedImportId === null) return;
    state.busy = true;
    elements.confirm.disabled = true;
    elements.cancel.disabled = true;
    const acknowledge = action === "confirm" && elements.acknowledgement.checked;
    try {
      const suffix = action === "confirm"
        ? `/confirm?acknowledgeIssues=${acknowledge}`
        : "/cancel";
      const data = await request(`/api/excel-imports/${state.selectedImportId}${suffix}`, {
        method: "POST",
      });
      renderDetails(data);
      showMessage(action === "confirm" ? "Import completed." : "Import cancelled.");
    } catch (error) {
      showError(error.message);
    } finally {
      state.busy = false;
      elements.cancel.disabled = false;
      elements.confirm.disabled = state.currentHasIssues && !elements.acknowledgement.checked;
      await loadHistory(0);
    }
  }

  elements.create.addEventListener("click", () => {
    if (!state.busy) {
      elements.uploadDialog.showModal();
    }
  });

  form.addEventListener("submit", event => {
    event.preventDefault();
  });

  elements.uploadDialog
    .querySelectorAll("[data-close-import-dialog]")
    .forEach(button => {
      button.addEventListener("click", () => {
        if (!state.busy && !state.inspecting) {
          elements.uploadDialog.close();
        }
      });
    });

  elements.uploadDialog.addEventListener("cancel", event => {
    if (state.busy || state.inspecting) {
      event.preventDefault();
    }
  });

  elements.uploadDialog.addEventListener("close", () => {
    elements.create.focus({ preventScroll: true });
  });

  elements.inspect.addEventListener("click", inspectWorkbook);
  elements.stage.addEventListener("click", stageWorkbook);
  elements.worksheet.addEventListener("change", populateHeaderRows);
  elements.headerRow.addEventListener("change", updateColumnChoices);
  elements.columns.forEach((select) => select.addEventListener("change", updateStageAvailability));
  elements.department.addEventListener("input", updateStageAvailability);
  elements.file.addEventListener("change", () => {
    if (controllers.inspect) controllers.inspect.abort();
    state.worksheets = [];
    elements.inspection.hidden = true;
    elements.worksheet.replaceChildren();
    elements.headerRow.replaceChildren();
    elements.columns.forEach((select) => select.replaceChildren());
    clearMessages("upload");
    updateStageAvailability();
  });
  elements.historyPrevious.addEventListener("click", () => loadHistory(Math.max(0, state.historyPage - 1)));
  elements.historyNext.addEventListener("click", () => loadHistory(state.historyPage + 1));
  elements.rowsPrevious.addEventListener("click", () =>
    loadDetails(state.selectedImportId, Math.max(0, state.rowPage - 1)));
  elements.rowsNext.addEventListener("click", () =>
    loadDetails(state.selectedImportId, state.rowPage + 1));
  elements.acknowledgement.addEventListener("change", () => {
    elements.confirm.disabled = !elements.acknowledgement.checked;
  });
  elements.confirm.addEventListener("click", () => mutateImport("confirm"));
  elements.cancel.addEventListener("click", () => mutateImport("cancel"));

  loadHistory();
})();
