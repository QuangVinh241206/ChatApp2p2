package com.p2p.chat.storage;

import com.p2p.chat.model.GroupRoom;

import java.util.List;
import java.util.Optional;

/**
 * Persistence contract for P2P groups in MongoDB.
 * TODO [Backend]: Implement MongoCollection<Document> CRUD for {@code groups} collection.
 */
public interface GroupRepository {

    void upsert(GroupRoom group);

    Optional<GroupRoom> findById(String groupId);

    List<GroupRoom> findAll();

    void deleteById(String groupId);
}
