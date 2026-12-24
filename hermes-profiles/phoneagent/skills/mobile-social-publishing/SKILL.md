---
name: mobile-social-publishing
description: Prepare and verify social media visuals and drafts using a controlled mobile device.
---

# Mobile social publishing

Use for preparing visual social posts through a controlled phone, especially when a generated image must be saved and attached to a draft.

## Workflow

1. Confirm the requested platform, exact account or handle, intended message and whether the user authorized a draft or actual publication. A request to prepare a post does not itself authorize publication.
2. If a visual is requested, generate it using the requested service where practical. For a supplied PDF logo, render the actual page with PyMuPDF `get_pixmap(alpha=True)`, crop to the alpha-channel bounding box and resize proportionally before compositing; this retains the original artwork and transparency. Inspect the finished image visually, including logo legibility and decorative elements overlapping text. Check text, handles and spelling; never invent an account or address. A response bubble or share button alone does not prove an image was generated.
3. Save the image on the phone: call `mobile_image_upload`, then run the `curl` command it returns in the terminal with the image's path. Use JPEG or PNG, 10 MB at most; the ticket works once and lasts 5 minutes, so ask for a new one for each image or retry. Only `"status": "saved"` means the image is in the phone's gallery (Hermes album, most recent image). On any other answer, report the exact error and stop: never go through a personal account, a public link or another app to move the file. Then verify that the target app's media picker shows it. Distinguish generated, saved, attached and published states; do not claim a later state from an earlier one.
4. Open the target social app and verify the active account before choosing media or composing a caption. An account mentioned in the content may be a different account from the one posting.
5. Prepare the requested caption and save as a draft when the app supports it. Reopen or otherwise visibly verify the draft and report the verified state. Never publish if only preparation was authorized.

## Mobile interface and authentication

- Start with accessibility observation; if the response content or a custom interface is absent from the tree, use a permitted screenshot and inspect it before taking action. Refresh element references after screen changes.
- If the requested service's app is difficult to operate, its web interface on the same phone may be a reasonable fallback. Verify the active session independently: being signed into an app does not establish that the browser is signed in.
- If the service explicitly requires sign-in for generation, ask the user to sign in themselves, then resume; do not collect credentials. Report honestly if no image or draft was created.
- When a service or app offers ambiguous confirmation, verify the next state rather than assuming a tap succeeded.
