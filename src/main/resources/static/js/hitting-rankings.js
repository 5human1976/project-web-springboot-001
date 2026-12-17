(() => {
    const mode = document.querySelector('.filters select[name="qualification"]');
    const minimum = document.querySelector('.filters input[name="minPA"]');
    if (mode && minimum) {
        const syncMinimum = () => {
            minimum.required = mode.value === "custom";
            minimum.disabled = !minimum.required;
            if (minimum.disabled) minimum.value = "";
        };
        mode.addEventListener("change", syncMinimum);
        window.addEventListener("pageshow", syncMinimum);
        syncMinimum();
    }
    const buttons = document.querySelectorAll(".hitting form button[type=submit]");
    document.querySelectorAll(".hitting form").forEach(form => {
        form.addEventListener("submit", () => buttons.forEach(button => { button.disabled = true; }));
    });
    window.addEventListener("pageshow", () => buttons.forEach(button => { button.disabled = false; }));
})();
