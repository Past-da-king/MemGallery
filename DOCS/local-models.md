# On-device models: what this app checks, and what to do when one does not answer

The app runs MediaPipe / LiteRT LLMs locally (`com.google.mediapipe:tasks-genai`). Settings, AI, **On-device model**.
The reference for the library itself is [local.md](local.md).

## What "the model says loaded" means

The green line in Settings now means one of two things, and it says which:

- **Model file ready**: a file was copied into the app's private storage. Nothing has opened it yet.
- **Model loaded and answered: "...":** the app opened the file with MediaPipe and the model produced a reply.
  This runs automatically after an import, and again whenever you tap **Test**.

If the model cannot be opened you get the reason in red instead, from one of these:

| What you see | What it means |
| --- | --- |
| That file is a web page, not a model | A `.task` download saved as an HTML page. Use the download button on the model page, not Save page. |
| That file is a PDF, not a model | Wrong file entirely. |
| That file is only N KB, far too small for a model | The download was cut off. Download again. |
| The model is too big for this phone's free memory | Close other apps, or use a smaller model (4-bit, 0.5B or 1B). |
| MediaPipe rejected the model (RET_CHECK ...) | The file is not a bundle this library version can open. Use the `.task` from the model page. |
| That file is not a MediaPipe model (Flatbuffer ...) | A `.tflite`, a LoRA adapter or a renamed file. |
| The local model did not answer within N seconds | The call was cut off instead of hanging. Try again, or use a smaller model. |

## Where to get a model

MediaPipe-compatible `.task` files: <https://ai.google.dev/edge/mediapipe/solutions/genai/llm_inference/index#models>
(the LiteRT community on Hugging Face publishes `gemma3-1b-it-int4.task` and friends).

Phones that work reliably: Pixel 8 and up, Samsung S23 and up, with 6 GB of RAM or more. The library does **not**
reliably support emulators.

## Token budget, and model names like `ekv256` / `ekv512`

MediaPipe sizes its KV cache from `maxTokens` (input **plus** output tokens). A model converted with a small cache
(`ekv256`, `ekv512`, `seq512`) cannot honour a large budget: asking for more than the model was converted with is a
common cause of a load that fails, or of a generation that never returns.

The app reads the number out of the file name and never asks for more than that:

- `...ekv256.task` / `...ekv512.task` -> 256 / 512
- `...ekv1280.task` -> 1280
- no number in the name -> 1024
- always clamped to 256..4096 (the old build asked for 8192 for every model)

A very small budget also means a very small prompt. The memory-analysis prompt (schema included) is a few hundred
tokens, so a 256-token model will usually answer with something that is not usable JSON. If the analysis says the
model answered but not with JSON, that is the model being too small, not a bug.

## A memory stuck on "Step 1 of 5"

Fixed in this branch. If you are on an older build, the reason is one of:

- the local model failed to load and the failure was swallowed by the worker, so the memory was never marked failed;
- a failure that happened to be an `IOException` was treated as a network error, so the memory went back to PENDING
  and was retried silently, forever;
- the app was closed (or a native crash / out-of-memory killed the worker) while the memory was PROCESSING, and
  nothing ever picked it up again.

In this build a failure is written on the memory with its reason, the processing screen shows it and offers **Try
again**, a memory left in PROCESSING by a dead process is released after 15 minutes, and only real network failures
are retried (at most 3 times).
