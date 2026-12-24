package com.amazonaws.guidance.customersupport.supervisor.tools;

/**
 * One page the browser sub-agent captured, on its way to the customer.
 *
 * <p>
 * The image travels as a data URL rather than as bytes because that is the shape it arrives in
 * and the shape it leaves in: the browser agent encodes it, and the stream writes it into a
 * JSON frame. Decoding it here to re-encode it a frame later would buy nothing.
 *
 * <p>
 * The model never sees one of these. {@link BrowserTool} keeps them out of the answer it
 * returns and files them in the {@link ScreenshotRelay} instead.
 *
 * @param url the address that was actually loaded, which may differ from the one asked for
 * @param width the viewport width the capture was taken at, null when the agent did not say
 * @param height the viewport height the capture was taken at, null when the agent did not say
 * @param dataUrl the PNG, as {@code data:image/png;base64,...}
 */
public record Screenshot(String url, Integer width, Integer height, String dataUrl) {
}
