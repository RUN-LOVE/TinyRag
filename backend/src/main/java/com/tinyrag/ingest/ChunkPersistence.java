package com.tinyrag.ingest;

import com.tinyrag.db.ChunkMapper;
import com.tinyrag.db.DocumentMapper;
import com.tinyrag.db.DocumentRow;
import com.tinyrag.ingest.DocumentVectorizer.VectorizedChunk;
import com.tinyrag.ingest.DocumentVectorizer.VectorizedDocument;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class ChunkPersistence {
    private final ChunkMapper chunks;
    private final DocumentMapper documents;

    public ChunkPersistence(ChunkMapper chunks, DocumentMapper documents) {
        this.chunks = chunks;
        this.documents = documents;
    }

    @Transactional
    public void replace(DocumentRow document, VectorizedDocument vectorized) {
        // 重试时替换旧分块。分块全部写入并更新 READY 后，事务才会提交。
        chunks.deleteForDocument(document.id);
        List<VectorizedChunk> embedded = vectorized.chunks();
        for (int index = 0; index < embedded.size(); index++) {
            VectorizedChunk chunk = embedded.get(index);
            String chunkId = document.id + ":" + index;
            chunks.insert(chunkId, document.id, document.workspaceId, index,
                    chunk.content(), vectorized.modelId(), chunk.vector());
        }
        if (documents.ready(document.id, embedded.size()) != 1) {
            throw new IllegalStateException("文档状态已改变");
        }
    }
}
