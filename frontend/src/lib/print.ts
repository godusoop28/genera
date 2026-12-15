/**
 * Control de Cambios #55: abre el diálogo de impresión del navegador con las páginas ya marcadas,
 * sin descargar ni abrir un archivo. Se imprime un marco oculto que solo contiene esas imágenes; el
 * navegador no dice si la persona imprimió o canceló, así que eso nunca se da por hecho.
 */
export async function printImages(title: string, pages: Blob[]): Promise<void> {
  const urls = pages.map((p) => URL.createObjectURL(p));
  const frame = document.createElement("iframe");
  frame.setAttribute("aria-hidden", "true");
  frame.style.cssText = "position:fixed;right:0;bottom:0;width:0;height:0;border:0";
  document.body.appendChild(frame);
  const doc = frame.contentDocument;
  const win = frame.contentWindow;
  const cleanUp = () => {
    frame.remove();
    urls.forEach((u) => URL.revokeObjectURL(u));
  };
  if (!doc || !win) {
    cleanUp();
    throw new Error("El navegador no permitió preparar la impresión.");
  }
  doc.title = title;
  const style = doc.createElement("style");
  style.textContent =
    "@page{margin:0}html,body{margin:0;padding:0}div{height:100vh;display:flex;align-items:center;justify-content:center;break-after:page;overflow:hidden}div:last-child{break-after:auto}img{max-width:100%;max-height:100%}";
  doc.head.appendChild(style);
  try {
    await Promise.all(
      urls.map((url) => {
        const page = doc.createElement("div");
        const img = doc.createElement("img");
        page.appendChild(img);
        doc.body.appendChild(page);
        img.src = url;
        return img.decode();
      }),
    );
  } catch {
    cleanUp();
    throw new Error("No se pudieron preparar las páginas para imprimir.");
  }
  // En varios navegadores print() regresa antes de que se cierre el diálogo: se limpia al terminar o al minuto.
  win.addEventListener("afterprint", () => window.setTimeout(cleanUp, 1000), { once: true });
  window.setTimeout(() => frame.isConnected && cleanUp(), 5 * 60_000);
  win.focus();
  win.print();
}
