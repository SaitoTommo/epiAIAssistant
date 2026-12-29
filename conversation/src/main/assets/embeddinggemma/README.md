# EmbeddingGemma 300M assets

Place the two official LiteRT assets in this directory before producing an APK:

- `embeddinggemma-300M_seq256_mixed-precision.tflite` (EmbeddingGemma 300M, 183 MB)
- `sentencepiece.model` (SentencePiece tokenizer, 4.68 MB)

The source is the gated official model repository:
<https://huggingface.co/litert-community/embeddinggemma-300m>

The app uses the local AI Edge RAG embedder, stores EmbeddingGemma's complete
768-dimensional normalized vectors in SQLite, and computes cosine similarity
on-device.

This repository intentionally does not contain a placeholder or an unverified
mirror of the model. If the files are absent, the feature remains available in
Settings. Users can open the official license page and manually download both
files into app-private storage with a Hugging Face Read Token. The token is used
for that download only and is never persisted. Deleting the downloaded model
also deletes the local short-term-memory SQLite vector database while retaining
the original conversations.
