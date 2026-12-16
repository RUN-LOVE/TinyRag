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
    public boolean replace(DocumentRow document, VectorizedDocument vectorized) {
        List<VectorizedChunk> embedded = vectorized.chunks();
        // 先按领取序号锁定文档。分块写入与 READY 同事务提交，旧消费者不能删除新分块。
        if (documents.ready(document.id, document.processingAttempt, embedded.size()) != 1) {
            return false;
        }
        chunks.deleteForDocument(document.id);
        for (int index = 0; index < embedded.size(); index++) {
            VectorizedChunk chunk = embedded.get(index);
            String chunkId = document.id + ":" + index;
            chunks.insert(chunkId, document.id, document.workspaceId, index,
                    chunk.content(), chunk.location(), vectorized.modelId(), chunk.vector());
        }
        return true;
    }
}
