(() => {
    const mode = document.querySelector('.filters select[name="qualification"]');
    const minimum = document.querySelector('.filters input[name="minIP"]');
    if (mode && minimum) {
        const syncMinimum = () => {
            minimum.required = mode.value === "custom";
            minimum.disabled = !minimum.required;
        };
        mode.addEventListener("change", syncMinimum);
        window.addEventListener("pageshow", syncMinimum);
        syncMinimum();
    }

    const forms = document.querySelectorAll(".pitching form");
    const buttons = document.querySelectorAll(".pitching button[type=submit]");
    let submitting = false;

    forms.forEach(form => {
        const button = form.querySelector("button[type=submit]");
        button.dataset.label = button.textContent;
        form.addEventListener("submit", event => {
            if (submitting) {
                event.preventDefault();
                return;
            }
            submitting = true;
            buttons.forEach(item => { item.disabled = true; });
            button.textContent = "取得中…";
        });
    });

    window.addEventListener("pageshow", () => {
        submitting = false;
        buttons.forEach(button => {
            button.disabled = false;
            button.textContent = button.dataset.label;
        });
    });
})();
