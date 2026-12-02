# ReFra text recognition packs

<!-- Generated from model-catalog-v2.json by OcrCatalogCoverageTest. Do not edit by hand. -->

ReFra reads text in photos on the device with PaddlePaddle PP-OCRv6 small and PP-OCRv5 mobile models (Apache-2.0).
Versions without internet access cannot download packs. Download the files below on another device,
copy them to the phone, then open **Settings › Smart features › Text recognition › Language packs ›
Add model files** and pick them. ReFra accepts a file only when its size and SHA-256 match this list;
file names do not matter.

Every pack needs the shared **text finder** and **text direction** models once. Each pack adds one recognizer file.

## Text finder and text direction (needed once)

| Model | File | Size | SHA-256 | Download |
| --- | --- | --- | --- | --- |
| `ppocrv6-small-det` | `ppocrv6-small-det-f16w.onnx` | 4985137 bytes | `e19af65e52ec531df98beb0c2d1117f41a0ca8419d3ccdc93daab1943a3bbc38` | [PaddlePaddle/PP-OCRv6_small_det_onnx@28fe5895c24f](https://raw.githubusercontent.com/IacobIonut01/ReFra/refs/heads/main/app/ml-models/catalog/hosted/ocr/ppocrv6-small-det-f16w.onnx) |

| Model | File | Size | SHA-256 | Download |
| --- | --- | --- | --- | --- |
| `pp-lcnet-x0-25-textline-ori` | `inference.onnx` | 1019454 bytes | `94a6a0a0425f2b5f08b5df72086f2d72abe40f1d22f6d12d2cd83674f11f2ff3` | [PaddlePaddle/PP-LCNet_x0_25_textline_ori_onnx@aea1f18d9733](https://huggingface.co/PaddlePaddle/PP-LCNet_x0_25_textline_ori_onnx/resolve/aea1f18d97338aaf84b463f90192f2820524a00a/inference.onnx) |

## Language packs

### Latin script

Reads: Afrikaans, Albanian, Azerbaijani, Basque, Bosnian, Catalan, Croatian, Czech, Danish, Dutch, Estonian, Filipino, Finnish, French, Galician, German, Hungarian, Icelandic, Indonesian, Irish, Italian, Kurdish, Latvian, Lithuanian, Luxembourgish, Malay, Maltese, Māori, Norwegian Bokmål, Norwegian Nynorsk, Occitan, Polish, Portuguese, Quechua, Romanian, Romansh, Serbian (Latin), Slovak, Slovenian, Spanish, Swahili, Swedish, Turkish, and English.

| Model | File | Size | SHA-256 | Download |
| --- | --- | --- | --- | --- |
| `ppocrv6-small-rec` | `ppocrv6-small-rec-f16w.onnx` | 10637751 bytes | `7f3071930ccf7cec00603438ca8d0b0778ac3f44517273d97619c912ee9728fa` | [PaddlePaddle/PP-OCRv6_small_rec_onnx@b8f84f0b80c5](https://raw.githubusercontent.com/IacobIonut01/ReFra/refs/heads/main/app/ml-models/catalog/hosted/ocr/ppocrv6-small-rec-f16w.onnx) |

### English only

Reads: English.

| Model | File | Size | SHA-256 | Download |
| --- | --- | --- | --- | --- |
| `ppocrv6-small-rec` | `ppocrv6-small-rec-f16w.onnx` | 10637751 bytes | `7f3071930ccf7cec00603438ca8d0b0778ac3f44517273d97619c912ee9728fa` | [PaddlePaddle/PP-OCRv6_small_rec_onnx@b8f84f0b80c5](https://raw.githubusercontent.com/IacobIonut01/ReFra/refs/heads/main/app/ml-models/catalog/hosted/ocr/ppocrv6-small-rec-f16w.onnx) |

### Chinese and Japanese

Reads: Japanese, Simplified Chinese, Traditional Chinese, and English.

| Model | File | Size | SHA-256 | Download |
| --- | --- | --- | --- | --- |
| `ppocrv6-small-rec` | `ppocrv6-small-rec-f16w.onnx` | 10637751 bytes | `7f3071930ccf7cec00603438ca8d0b0778ac3f44517273d97619c912ee9728fa` | [PaddlePaddle/PP-OCRv6_small_rec_onnx@b8f84f0b80c5](https://raw.githubusercontent.com/IacobIonut01/ReFra/refs/heads/main/app/ml-models/catalog/hosted/ocr/ppocrv6-small-rec-f16w.onnx) |

### Korean

Reads: Korean, and English.

| Model | File | Size | SHA-256 | Download |
| --- | --- | --- | --- | --- |
| `pp-ocrv5-mobile-rec-korean` | `inference.onnx` | 13418787 bytes | `92f0b7785e64fc9090106a241cf4c1eb97472824558272751b88a2a4476d3a08` | [PaddlePaddle/korean_PP-OCRv5_mobile_rec_onnx@5c6f574b8e22](https://huggingface.co/PaddlePaddle/korean_PP-OCRv5_mobile_rec_onnx/resolve/5c6f574b8e2230adf4287b33e736d71b9fabd28e/inference.onnx) |

### Cyrillic script · Belarusian, Russian, Ukrainian

Reads: Belarusian, Russian, Ukrainian, and English.

| Model | File | Size | SHA-256 | Download |
| --- | --- | --- | --- | --- |
| `pp-ocrv5-mobile-rec-eslav` | `inference.onnx` | 7887627 bytes | `b3018ef2b09a0250b6e0c8e871c927098363e5fd4df890cc68e8358eb0aaf1bd` | [PaddlePaddle/eslav_PP-OCRv5_mobile_rec_onnx@9a32171fc571](https://huggingface.co/PaddlePaddle/eslav_PP-OCRv5_mobile_rec_onnx/resolve/9a32171fc5718746875e1a261818884517975013/inference.onnx) |

### Cyrillic script

Reads: Bashkir, Belarusian, Bulgarian, Chechen, Chuvash, Kazakh, Kyrgyz, Macedonian, Mongolian, Russian, Serbian, Tajik, Tatar, Tuvinian, Ukrainian, and English.

| Model | File | Size | SHA-256 | Download |
| --- | --- | --- | --- | --- |
| `pp-ocrv5-mobile-rec-cyrillic` | `inference.onnx` | 8048799 bytes | `5371ee1ddaa7983cc62d0818d99e982b6804638c85e4f960d59a574094e172e5` | [PaddlePaddle/cyrillic_PP-OCRv5_mobile_rec_onnx@2cef88145434](https://huggingface.co/PaddlePaddle/cyrillic_PP-OCRv5_mobile_rec_onnx/resolve/2cef88145434beb8afa9dd82d77d799eb1ad7b29/inference.onnx) |

### Arabic script

Reads: Arabic, Central Kurdish, Pashto, Persian, Sindhi, Urdu, Uyghur, and English.

| Model | File | Size | SHA-256 | Download |
| --- | --- | --- | --- | --- |
| `pp-ocrv5-mobile-rec-arabic` | `inference.onnx` | 7998947 bytes | `799113ebf267fbe742deb99eb36e8d42c9ddc5291ceacf92add41b4d52a59110` | [PaddlePaddle/arabic_PP-OCRv5_mobile_rec_onnx@14aaedcd7582](https://huggingface.co/PaddlePaddle/arabic_PP-OCRv5_mobile_rec_onnx/resolve/14aaedcd75825982689ecf5cd64ab33ee083215a/inference.onnx) |

### Devanagari script

Reads: Bhojpuri, Hindi, Konkani, Maithili, Marathi, Nepali, Sanskrit, and English.

| Model | File | Size | SHA-256 | Download |
| --- | --- | --- | --- | --- |
| `pp-ocrv5-mobile-rec-devanagari` | `inference.onnx` | 7912311 bytes | `cb789212ce96c69d3e74728ae4309d179281d68cb3945d0616b67cafab41c986` | [PaddlePaddle/devanagari_PP-OCRv5_mobile_rec_onnx@251aec19e367](https://huggingface.co/PaddlePaddle/devanagari_PP-OCRv5_mobile_rec_onnx/resolve/251aec19e36739540d35e2cc943f6aa7503b98e5/inference.onnx) |

### Greek script

Reads: Greek, and English.

| Model | File | Size | SHA-256 | Download |
| --- | --- | --- | --- | --- |
| `pp-ocrv5-mobile-rec-greek` | `inference.onnx` | 7808735 bytes | `2acf17fcaea2bc81b878e311e6263b8885f48bb03796f75f9f30ed3242bbaa6d` | [PaddlePaddle/el_PP-OCRv5_mobile_rec_onnx@8152b89d2ee0](https://huggingface.co/PaddlePaddle/el_PP-OCRv5_mobile_rec_onnx/resolve/8152b89d2ee0e1d4c92decab75fe75e5e3d836b6/inference.onnx) |

### Thai script

Reads: Thai, and English.

| Model | File | Size | SHA-256 | Download |
| --- | --- | --- | --- | --- |
| `pp-ocrv5-mobile-rec-thai` | `inference.onnx` | 7891015 bytes | `27618be66018f8598ac0a526a593f9f1cebf794e7eded93428e8fb016e537f5f` | [PaddlePaddle/th_PP-OCRv5_mobile_rec_onnx@1d4adbbafb10](https://huggingface.co/PaddlePaddle/th_PP-OCRv5_mobile_rec_onnx/resolve/1d4adbbafb1034a2fd6618498575b81ea7b69f69/inference.onnx) |

### Tamil script

Reads: Tamil, and English.

| Model | File | Size | SHA-256 | Download |
| --- | --- | --- | --- | --- |
| `pp-ocrv5-mobile-rec-tamil` | `inference.onnx` | 7885691 bytes | `c6d2b682d2a0ea4cb1fccdba295976f93fd439964d16cdc666cadef531accbee` | [PaddlePaddle/ta_PP-OCRv5_mobile_rec_onnx@0db89798af0d](https://huggingface.co/PaddlePaddle/ta_PP-OCRv5_mobile_rec_onnx/resolve/0db89798af0d5218fad9ea7ace0557526e9077f1/inference.onnx) |

### Telugu script

Reads: Telugu, and English.

| Model | File | Size | SHA-256 | Download |
| --- | --- | --- | --- | --- |
| `pp-ocrv5-mobile-rec-telugu` | `inference.onnx` | 7898759 bytes | `8238bfc46d4cffe720ed6706e3842802467343497428693ff2bfb4e6b3caa36b` | [PaddlePaddle/te_PP-OCRv5_mobile_rec_onnx@f1197c834302](https://huggingface.co/PaddlePaddle/te_PP-OCRv5_mobile_rec_onnx/resolve/f1197c83430241c58c64b0952b3a80366d04eeba/inference.onnx) |

## Not available yet

No on-device model reads Bangla, Hebrew, Odia, Punjabi, Vietnamese yet.
ReFra does not substitute another pack for them.
