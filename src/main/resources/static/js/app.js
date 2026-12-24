document.addEventListener("click", (event) => {
  const toggle = event.target.closest("[data-password-toggle]");
  if (!toggle) {
    return;
  }

  const input = document.getElementById(toggle.getAttribute("aria-controls"));
  if (!(input instanceof HTMLInputElement)) {
    return;
  }

  const passwordVisible = input.type === "password";
  input.type = passwordVisible ? "text" : "password";
  toggle.setAttribute("aria-pressed", String(passwordVisible));
  toggle.setAttribute("aria-label", passwordVisible ? "Hide password" : "Show password");
  const icon = toggle.querySelector("[data-password-icon]");
  const iconSource = passwordVisible ? toggle.dataset.passwordShowIcon : toggle.dataset.passwordHideIcon;
  if (icon && iconSource) {
    icon.setAttribute("src", iconSource);
  }
});

document.addEventListener("click", (event) => {
  document.querySelectorAll("details[data-dismiss-on-escape][open]").forEach((menu) => {
    if (!menu.contains(event.target)) {
      menu.removeAttribute("open");
    }
  });
});

document.addEventListener("keydown", (event) => {
  if (event.key !== "Escape") {
    return;
  }

  document.querySelectorAll("details[data-dismiss-on-escape][open]").forEach((menu) => {
    menu.removeAttribute("open");
    menu.querySelector("summary")?.focus();
  });
});

const installButtons = document.querySelectorAll("[data-pwa-install]");
const installGuidance = document.querySelectorAll("[data-pwa-install-guidance]");
const appToast = document.getElementById("app-toast");
let deferredInstallPrompt = null;
let waitingUpdateRegistration = null;
let refreshAfterUpdate = false;
let refreshingForUpdate = false;

function isStandaloneDisplay() {
  const standaloneMedia = typeof window.matchMedia === "function"
    && window.matchMedia("(display-mode: standalone)").matches;
  return standaloneMedia || navigator.standalone === true;
}

function updateInstallOptions() {
  const standalone = isStandaloneDisplay();
  for (const button of installButtons) {
    button.hidden = standalone || deferredInstallPrompt === null;
  }

  const showManualInstructions = !standalone
    && deferredInstallPrompt === null
    && !("BeforeInstallPromptEvent" in window);
  for (const guidance of installGuidance) {
    guidance.hidden = !showManualInstructions;
  }
}

window.addEventListener("beforeinstallprompt", (event) => {
  event.preventDefault();
  deferredInstallPrompt = event;
  updateInstallOptions();
});

window.addEventListener("appinstalled", () => {
  deferredInstallPrompt = null;
  updateInstallOptions();
});

document.addEventListener("click", async (event) => {
  const installButton = event.target.closest("[data-pwa-install]");
  if (!installButton || !deferredInstallPrompt) {
    return;
  }

  const prompt = deferredInstallPrompt;
  deferredInstallPrompt = null;
  updateInstallOptions();
  try {
    await prompt.prompt();
    const choice = await prompt.userChoice;
    if (choice.outcome === "accepted") {
      updateInstallOptions();
    }
  } catch (error) {
    console.warn("The app installation prompt could not be opened.", error);
  }
});

function showUpdateNotice(registration) {
  if (!appToast) {
    return;
  }

  const message = document.createElement("span");
  message.textContent = "A new version is ready.";
  const button = document.createElement("button");
  button.className = "toast-action";
  button.type = "button";
  button.dataset.pwaUpdate = "";
  button.textContent = "Refresh to update";
  appToast.replaceChildren(message, button);
  appToast.hidden = false;
  waitingUpdateRegistration = registration;
}

function watchInstallingWorker(registration) {
  const worker = registration.installing;
  if (!worker) {
    return;
  }

  worker.addEventListener("statechange", () => {
    if (worker.state === "installed" && registration.active) {
      showUpdateNotice(registration);
    }
  });
}

function hasActiveFormOperation() {
  return document.querySelector(
    'form[data-pwa-operation-active="true"], form[data-pwa-submitting="true"], form[data-pwa-dirty="true"]',
  ) !== null || [...document.querySelectorAll('input[type="file"]')]
    .some((input) => input.files && input.files.length > 0);
}

document.addEventListener("input", (event) => {
  if (event.target instanceof HTMLInputElement || event.target instanceof HTMLTextAreaElement) {
    event.target.form?.setAttribute("data-pwa-dirty", "true");
  }
});

document.addEventListener("change", (event) => {
  if (event.target instanceof HTMLInputElement || event.target instanceof HTMLSelectElement) {
    event.target.form?.setAttribute("data-pwa-dirty", "true");
  }
});

document.addEventListener("submit", (event) => {
  if (event.target instanceof HTMLFormElement) {
    event.target.setAttribute("data-pwa-submitting", "true");
  }
}, true);

document.addEventListener("click", (event) => {
  const updateButton = event.target.closest("[data-pwa-update]");
  if (!updateButton || !appToast) {
    return;
  }

  if (hasActiveFormOperation()) {
    const message = appToast.querySelector("span");
    if (message) {
      message.textContent = "Finish your current form or upload before refreshing.";
    }
    return;
  }

  if (waitingUpdateRegistration?.waiting) {
    refreshAfterUpdate = true;
    waitingUpdateRegistration.waiting.postMessage({ type: "ACTIVATE_PWA_UPDATE" });
    updateButton.disabled = true;
    updateButton.textContent = "Refreshing…";
  }
});

if ("serviceWorker" in navigator) {
  const registerServiceWorker = async () => {
    try {
      const registration = await navigator.serviceWorker.register("/service-worker.js", { scope: "/" });
      registration.addEventListener("updatefound", () => watchInstallingWorker(registration));
      if (registration.waiting && navigator.serviceWorker.controller) {
        showUpdateNotice(registration);
      }
    } catch (error) {
      console.warn("The service worker could not be registered; the app remains available online.", error);
    }
  };

  if (document.readyState === "complete") {
    registerServiceWorker();
  } else {
    window.addEventListener("load", registerServiceWorker, { once: true });
  }

  navigator.serviceWorker.addEventListener("controllerchange", () => {
    if (refreshAfterUpdate && !refreshingForUpdate) {
      refreshingForUpdate = true;
      window.location.reload();
    }
  });
}
window.showToast = function (type, message) {
    const host = document.getElementById("app-feedback-toasts");

    if (!host) return;

    const icons = {
        success: "✓",
        error: "!",
        warning: "!",
        info: "i"
    };

    const validType = Object.hasOwn(icons, type) ? type : "info";

    const toast = document.createElement("div");
    toast.className =
        `app-feedback app-feedback--${validType} feedback-toast`;

    const icon = document.createElement("span");
    icon.className = "app-feedback__icon";
    icon.setAttribute("aria-hidden", "true");
    icon.textContent = icons[validType];

    const text = document.createElement("span");
    text.className = "feedback-toast__message";
    text.textContent = String(message);

    const close = document.createElement("button");
    close.type = "button";
    close.className = "feedback-toast__close";
    close.setAttribute("aria-label", "Dismiss notification");
    close.textContent = "×";

    let timer;

    function dismiss() {
        clearTimeout(timer);
        toast.remove();
    }

    function scheduleDismissal() {
        clearTimeout(timer);

        if (validType === "success" || validType === "info") {
            timer = setTimeout(dismiss, 6000);
        }
    }

    close.addEventListener("click", dismiss);
    toast.addEventListener("mouseenter", () => clearTimeout(timer));
    toast.addEventListener("mouseleave", scheduleDismissal);
    toast.addEventListener("focusin", () => clearTimeout(timer));
    toast.addEventListener("focusout", scheduleDismissal);

    toast.append(icon, text, close);
    host.append(toast);

    scheduleDismissal();
};

updateInstallOptions();
