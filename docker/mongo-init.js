// Khởi tạo database, collections và indexes mặc định cho ChatApp2p2
// Chỉ tự động chạy lần đầu khi volume chatapp_mongo_data còn trống.

const dbName = process.env.MONGO_INITDB_DATABASE || "chatapp_p2p";
const appDb = db.getSiblingDB(dbName);

appDb.createCollection("chats");
appDb.chats.createIndex({ conversationId: 1, timestamp: -1 });

appDb.createCollection("groups");
appDb.groups.createIndex({ groupId: 1 }, { unique: true });

appDb.createCollection("transfer_history");
appDb.transfer_history.createIndex({ startedAt: -1 });
appDb.transfer_history.createIndex({ fileName: "text", peerOrGroupName: "text" });

appDb.createCollection("transfer_checkpoints");
appDb.transfer_checkpoints.createIndex({ transferId: 1 }, { unique: true });

print(`[mongo-init] Initialized database '${dbName}' with collections & indexes.`);
