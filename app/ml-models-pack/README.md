# ML Models Directory

This module contains the on-device machine learning models used by the ReFra application. To keep the base APK size compact, models are downloaded on-demand under **Settings > Smart Features**, unless bundled in a specific `withML` build variant.

---

## 1. Smart Search & Classification Models (CLIP)

Used for semantic search queries and automatic image classification.

> **Do not move these files.** They are committed at the repo-root `ml-models/src/main/assets/` because every released build downloads them from that exact raw.githubusercontent URL on `main` (raw.githubusercontent follows neither redirects nor symlinks). `stageLegacyHostedModels` copies them into this module's `src/main/assets/` before packaging; the staged copies are git-ignored.

*   **Tokenizer Vocab (`vocab.json`):**
    *   **Source:** OpenAI CLIP / Hugging Face `openai/clip-vit-base-patch32`
    *   **URL:** `https://raw.githubusercontent.com/IacobIonut01/ReFra/refs/heads/main/ml-models/src/main/assets/vocab.json`
    *   **SHA-256:** `e089ad92ba36837a0d31433e555c8f45fe601ab5c221d4f607ded32d9f7a4349`
*   **Tokenizer Merges (`merges.txt`):**
    *   **Source:** OpenAI CLIP / Hugging Face `openai/clip-vit-base-patch32`
    *   **URL:** `https://raw.githubusercontent.com/IacobIonut01/ReFra/refs/heads/main/ml-models/src/main/assets/merges.txt`
    *   **SHA-256:** `9fd691f7c8039210e0fced15865466c65820d09b63988b0174bfe25de299051a`
*   **Textual Encoder (`textual_quant.onnx`):**
    *   **Description:** Quantized INT8 textual CLIP model for embedding text search queries.
    *   **URL:** `https://raw.githubusercontent.com/IacobIonut01/ReFra/refs/heads/main/ml-models/src/main/assets/textual_quant.onnx`
    *   **SHA-256:** `1ebb71a5ea1897823a829af8fc8168c5cfff761969bb62aee1fafdf5a2788aba`
*   **Visual Encoder (`visual_quant.onnx`):**
    *   **Description:** Quantized INT8 visual CLIP model for indexing gallery images.
    *   **URL:** `https://raw.githubusercontent.com/IacobIonut01/ReFra/refs/heads/main/ml-models/src/main/assets/visual_quant.onnx`
    *   **SHA-256:** `a2fbb26b5f6ab5c79dd9bf99ab2dbac4711abc88dc2e20afc02a0827aa3d59c2`

---

## 2. Subject Cutout Models

Used for isolating foreground subjects in the media viewer on long-press. These are stored under `ml-models/segment/` for local testing.

### A. YOLO26-seg (Nano & Large) — Fast Cutouts
Instant, single-pass instance segmentation models optimized for COCO classes.
*   **YOLO26-seg (Nano):** `yolo26n-seg.onnx` (~10.7 MB)
    *   **Source:** Ultralytics YOLO26 Nano Segment model exported to ONNX (opset 12).
    *   **Download URL:** `https://huggingface.co/zwh20081/yolo26-onnx/resolve/main/yolo26n-seg.onnx`
    *   **SHA-256 Checksum:** `e3b81408f09f03f01c47c0aa375df6a2986837cb8a7626361e45c948950b9c3c`
*   **YOLO26-seg (Large):** `yolo26l-seg.onnx` (~107.1 MB)
    *   **Source:** Ultralytics YOLO26 Large Segment model exported to ONNX (opset 12).
    *   **SHA-256 Checksum:** `4d79b823b8a2513d04ef93b9737fc4a1246a06188b2c33df89d99414dcbca1ac`
    *   **Notes:** Provides significantly cleaner initial segments but has a larger download size. Used for local evaluation and high-performance devices.

### B. MobileSAM — Interactive Point Refinement
A two-stage Segment Anything Model optimized for edge devices, allowing users to tap to add/subtract regions to refine the mask. **These two files are bundled in this module's `src/main/assets/` for the `withML` variant** (and mirrored via `BASE_DOWNLOAD_URL` for on-demand download in `noML` builds).
*   **Image Encoder:** `mobile_sam_image_encoder.onnx` (~28.1 MB)
    *   **Source:** Acly's MobileSAM ONNX Export (Hugging Face `Acly/MobileSAM`)
    *   **Download URL:** `https://huggingface.co/Acly/MobileSAM/resolve/main/mobile_sam_image_encoder.onnx`
    *   **SHA-256 Checksum:** `580f5fb648ea1062c0aabc26217aed56921985f03f0cbbd852bba81d760cc749`
*   **Mask Decoder:** `sam_mask_decoder_single.onnx` (~16.5 MB)
    *   **Source:** Acly's MobileSAM Single-Mask ONNX Decoder Export (Hugging Face `Acly/MobileSAM`)
    *   **Download URL:** `https://huggingface.co/Acly/MobileSAM/resolve/main/sam_mask_decoder_single.onnx`
    *   **SHA-256 Checksum:** `93915fc7c993ab9d59ab8c9ccd3bce37f7509c81ab4150a74abd4d2abbd8570d`

> **License & attribution:** MobileSAM is released under the **Apache License 2.0** by Chaoning Zhang et al.
> ("Faster Segment Anything: Towards Lightweight SAM for Mobile Applications", 2023), building on Meta AI's
> Segment Anything Model (SAM). The ONNX exports used here are redistributed from the Hugging Face repository
> [`Acly/MobileSAM`](https://huggingface.co/Acly/MobileSAM) under the same Apache-2.0 terms. The bundled copies
> in `src/main/assets/` are byte-for-byte identical to the upstream files (verify via the SHA-256 checksums above).

---

## 3. Faces & People Models

Used for fully on-device Person grouping in the Library and the editor's automatic face-blur action. Face grouping comes in two tiers (`FaceModel`): **Balanced** (default) and **Accurate**. Both share the detector and differ in the embedder and the detection resolution (640 px for Balanced, 960 px for Accurate). **The detector and the Balanced embedder are bundled in this module's `src/main/assets/` for the `withML` variant.** The Accurate embedder is never bundled, so it is downloaded on demand in every variant that has network access. `noML` builds download everything on demand.

### A. Face Detection — YuNet (shape-relaxed)
Detects faces with five landmarks (eyes, nose tip, mouth corners), which the embedders need for alignment. Powers People and the editor's **"Blur faces"** action.
*   **Detector:** `face_detection_yunet_2023mar_int8_dynamic.onnx` (~95 KB)
    *   **Upstream:** OpenCV Zoo `opencv/face_detection_yunet`, file `face_detection_yunet_2023mar_int8.onnx`
    *   **Upstream URL:** `https://huggingface.co/opencv/face_detection_yunet/resolve/main/face_detection_yunet_2023mar_int8.onnx`
    *   **Upstream SHA-256:** `321aa5a6afabf7ecc46a3d06bfab2b579dc96eb5c3be7edd365fa04502ad9294`
    *   **Modification:** upstream declares a static `1x3x640x640` input. The input height/width and the output anchor counts are declared symbolic (`H`, `W`, `N`) and the stale `value_info` entries are dropped, so the same graph runs at both tiers' resolutions. Nodes and weights are byte-identical to upstream. Produced by `export_dynamic_yunet.py` in the face model experiments.
    *   **Download URL:** `https://raw.githubusercontent.com/IacobIonut01/ReFra/refs/heads/main/app/ml-models-pack/src/main/assets/face_detection_yunet_2023mar_int8_dynamic.onnx` (hosted in this repo because it is a modified file; do not move it, released builds download it from this exact path on `main`)
    *   **SHA-256 Checksum:** `311c12ed8500c89b3950f68864cf0415b0a62ec1ec9e649c8a2b0347f359ac5e`

> **License & attribution:** YuNet is released under the **MIT License**. The notice below applies to the modified copy shipped here.
>
> ```
> MIT License
>
> Copyright (c) 2020 Shiqi Yu <shiqi.yu@gmail.com>
>
> Permission is hereby granted, free of charge, to any person obtaining a copy
> of this software and associated documentation files (the "Software"), to deal
> in the Software without restriction, including without limitation the rights
> to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
> copies of the Software, and to permit persons to whom the Software is
> furnished to do so, subject to the following conditions:
>
> The above copyright notice and this permission notice shall be included in all
> copies or substantial portions of the Software.
>
> THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
> IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
> FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
> AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
> LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
> OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
> SOFTWARE.
> ```

### B. Face Recognition, Balanced — SFace int8
Face-embedding model (aligned 112x112 crop → 128-d) used to group the same person across photos, fully on-device. Requires the detector above.
*   **Recognizer:** `face_recognition_sface_2021dec_int8.onnx` (~9.4 MB)
    *   **Source:** OpenCV Zoo `opencv/face_recognition_sface`
    *   **Download URL:** `https://huggingface.co/opencv/face_recognition_sface/resolve/main/face_recognition_sface_2021dec_int8.onnx`
    *   **SHA-256 Checksum:** `2b0e941e6f16cc048c20aee0c8e31f569118f65d702914540f7bfdc14048d78a`

### C. Face Recognition, Accurate — SFace fp32
The full-precision SFace model behind the Accurate tier. Download-only; never bundled.
*   **Recognizer:** `face_recognition_sface_2021dec.onnx` (~36.9 MB)
    *   **Source:** OpenCV Zoo `opencv/face_recognition_sface`
    *   **Download URL:** `https://huggingface.co/opencv/face_recognition_sface/resolve/main/face_recognition_sface_2021dec.onnx`
    *   **SHA-256 Checksum:** `0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79`

> **License & attribution:** SFace is released by OpenCV Zoo under the **Apache License 2.0** (Zhong et al., "SFace: Sigmoid-Constrained Hypersphere Loss for Robust Face Recognition", arXiv:2205.12010). Upstream does not document the training data; the artifact license is Apache-2.0 and OpenCV distributes it as its reference face recognizer. The bundled int8 copy is byte-for-byte identical to the upstream file (verify via the SHA-256 checksum above).

> **Note:** Detection works independently of recognition, so auto face-blur functions with only the detector installed.

---

## Large models: split & reassemble (GitHub 100 MB limit)

GitHub rejects any file over 100 MB, so oversized model assets (e.g. `model_q4.onnx_data`, ~166 MB) are **not** committed whole. Instead they are split into `<100 MB` parts committed under `src/main/model-parts/`, tracked by `src/main/model-parts/manifest.json`, and reassembled into `src/main/assets/` automatically at build time. This is model-agnostic — nothing is hard-coded to a specific file.

Gradle tasks (module `:ml-models`):

*   **`splitLargeModels`** — developer helper. Detects any asset in `src/main/assets/` over the limit, splits it into `<name>.partNNN` parts under `model-parts/`, records the part list + SHA-256 + size in `manifest.json`, deletes the monolith from `assets/`, and updates the managed block in the repo-root `.gitignore`.
*   **`assembleModels`** — runs automatically before packaging (APK asset merge and the AAB asset pack). Concatenates the parts back into `src/main/assets/<name>` and verifies the SHA-256.
*   **`checkModelSizes`** — build/CI guard. Fails the build if an **unmanaged** asset exceeds 100 MB, pointing you to `splitLargeModels`.

### Adding a new large model
1. Drop the model file into `src/main/assets/`.
2. Run `./gradlew :ml-models:splitLargeModels`.
3. Commit the generated `src/main/model-parts/` parts + `manifest.json` and the `.gitignore` change. **Do not** commit the reassembled file in `assets/` (it is git-ignored).

Config lives at the top of `ml-models/build.gradle.kts` (`mlSourceDirs`, `mlPartsDir`, `mlMaxBytes`, `mlPartBytes`). Manual reassembly for inspection: `cat src/main/model-parts/model_q4.onnx_data.part* > src/main/assets/model_q4.onnx_data`.

---

## 4. Alternative/Evaluated Models (Reference Only)

*   **Qualcomm FastSAM-X:**
    *   **Model Files:** `fastsam_x.onnx` (~137 KB) + `fastsam_x.data` (~288 MB)
    *   **Source:** Qualcomm AI Hub models (Snapdragon optimized single-pass instance segmentation).
    *   **LFS URL:** `https://qaihub-public-assets.s3.us-west-2.amazonaws.com/qai-hub-models/models/fastsam_x/releases/v0.56.0/fastsam_x-onnx-float.zip`
    *   **Notes:** Evaluated during research. Excels at class-agnostic single-pass segmentation but does not support interactive point prompts and is too large for general mobile distribution.
