import { createPreviewWorker } from "../guardian-preview-worker.mjs";

// Use a dedicated, pinned session. Never switch roles on a shared pool.
export function createStagingSweep({postgres, archive, pairId}, options) {
  if (typeof pairId !== "string" || !/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(pairId)) {
    throw Error("Missing staging pair UUID");
  }
  const sweep = createPreviewWorker(postgres, archive, options);
  return async () => {
    // Verify both bindings before any mutation, including expiry cleanup.
    const {rows} = await postgres.query(`
      SELECT pair_id FROM guardian_private.preview_stage
      WHERE singleton AND current_user = 'guardian_preview_stage'`);
    const marker = await archive.prepare("SELECT pair_id FROM preview_stage WHERE singleton=1").first();
    if (rows[0]?.pair_id !== pairId || marker?.pair_id !== pairId) {
      throw Error("Guardian staging bindings do not match");
    }
    return sweep();
  };
}
