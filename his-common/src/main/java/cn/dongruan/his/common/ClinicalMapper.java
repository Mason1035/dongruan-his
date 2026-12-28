package cn.dongruan.his.common;

import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface ClinicalMapper {
    // A null complaint means cleared. An empty one is a valid partial draft.
    record Draft(int revision, int baseRevision, String complaint, String history, String allergy,
            String diagnosis, String advice, LocalDateTime updatedAt, Domain.ChartFields details) {}

    @Select("""
        SELECT d.revision,d.base_revision,d.complaint,d.history,d.allergy,d.diagnosis,d.advice,d.updated_at,x.details
        FROM visit_note_draft d LEFT JOIN clinical_draft_detail x ON d.register_id=x.register_id
             AND d.owner_account=x.owner_account AND d.revision=x.revision
        WHERE d.register_id=#{id} AND d.owner_account=#{owner}
        """)
    Draft draft(long id, String owner);

    @Insert("""
        INSERT INTO visit_note_draft(register_id,owner_account,revision,base_revision,
            complaint,history,allergy,diagnosis,advice,updated_at)
        VALUES(#{id},#{owner},#{draft.revision},#{draft.baseRevision},#{draft.complaint},
            #{draft.history},#{draft.allergy},#{draft.diagnosis},#{draft.advice},#{draft.updatedAt})
        """)
    void addDraft(long id, String owner, Draft draft);

    @Update("""
        UPDATE visit_note_draft SET revision=#{draft.revision},base_revision=#{draft.baseRevision},
            complaint=#{draft.complaint},history=#{draft.history},allergy=#{draft.allergy},
            diagnosis=#{draft.diagnosis},advice=#{draft.advice},updated_at=#{draft.updatedAt}
        WHERE register_id=#{id} AND owner_account=#{owner} AND revision=#{draft.revision}-1
        """)
    int updateDraft(long id, String owner, Draft draft);

    @Delete("DELETE FROM visit_note_draft WHERE register_id=#{id}")
    void finishDrafts(long id);

    @Insert("""
        INSERT INTO clinical_draft_detail(register_id,owner_account,revision,details)
        VALUES (#{id},#{owner},#{draft.revision},#{draft.details})
        ON DUPLICATE KEY UPDATE revision=#{draft.revision},details=#{draft.details}
        """)
    void putDraftFields(long id, String owner, Draft draft);

    @Update("UPDATE clinical_draft_detail SET details=NULL WHERE register_id=#{id}")
    void clearDraftFields(long id);

    record Favorite(long id, String title, String payload, int revision, LocalDateTime updatedAt) {}
    String FAVORITES = "SELECT id,title,payload,revision,updated_at FROM rx_favorite WHERE owner_account=#{owner} ";

    @Select(FAVORITES + "ORDER BY updated_at DESC,id DESC")
    List<Favorite> favorites(String owner);

    @Select(FAVORITES + "AND id=#{id} FOR UPDATE")
    Favorite lockFavorite(String owner, long id);

    @Insert("""
        INSERT INTO rx_favorite(owner_account,title,payload,revision,updated_at)
        VALUES(#{owner},#{title},#{payload},1,#{now})
        """)
    void addFavorite(String owner, String title, String payload, LocalDateTime now);

    @Update("""
        UPDATE rx_favorite SET title=#{title},payload=#{payload},revision=revision+1,updated_at=#{now}
        WHERE owner_account=#{owner} AND id=#{id} AND revision=#{revision}
        """)
    int updateFavorite(String owner, long id, int revision, String title, String payload, LocalDateTime now);

    @Delete("DELETE FROM rx_favorite WHERE owner_account=#{owner} AND id=#{id} AND revision=#{revision}")
    int deleteFavorite(String owner, long id, int revision);

    @Select("SELECT COUNT(*) FROM clinical_alert WHERE register_id=#{id} AND closed_at IS NULL")
    int pendingAlert(long id);

    class Task {
        public long orderId;
        public int revision;
        public String stage, barcode, sampleType, startedBy, recordedBy, authorAccount, draftText,
                imageCode, returnReason, reviewer;
        public LocalDateTime appointmentAt, startedAt, recordedAt, updatedAt;
        public String deviceCode, deviceName, roomName, briefing;
        public LocalDateTime endsAt, checkedAt, calledAt;
    }

    @Select("""
        SELECT t.*,b.device_code,b.device_name,b.room_name,b.ends_at,b.briefing,b.checked_at,b.called_at
        FROM clinical_task t LEFT JOIN clinical_device_booking b ON t.order_id=b.order_id
        WHERE t.order_id=#{orderId}
        """)
    Task task(long orderId);

    @Select("SELECT * FROM clinical_task WHERE order_id=#{orderId} FOR UPDATE")
    Task lockTask(long orderId);

    // For batch reads never fetch a preliminary report, its author, or a reviewer's return note.
    @Select("""
        <script>
        SELECT t.order_id,stage,revision,appointment_at,barcode,sample_type,started_at,recorded_at,updated_at,
            CASE WHEN stage='COMPLETED' THEN image_code END AS image_code,
            CASE WHEN stage='COMPLETED' THEN reviewer END AS reviewer,
            b.device_code,b.device_name,b.room_name,b.ends_at,b.briefing,b.checked_at,b.called_at
        FROM clinical_task t LEFT JOIN clinical_device_booking b ON t.order_id=b.order_id WHERE t.order_id IN
        <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
        </script>
        """)
    List<Task> progress(@Param("ids") List<Long> ids);

    @Insert("""
        INSERT INTO clinical_task(order_id,stage,revision,appointment_at,barcode,sample_type,
            started_at,started_by,updated_at)
        VALUES(#{orderId},#{stage},#{revision},#{appointmentAt},#{barcode},#{sampleType},
            #{startedAt},#{startedBy},#{updatedAt})
        """)
    void addTask(Task task);

    @Update("""
        UPDATE clinical_task SET stage=#{stage},revision=#{revision},appointment_at=#{appointmentAt},barcode=#{barcode},
            recorded_at=#{recordedAt},recorded_by=#{recordedBy},author_account=#{authorAccount},
            draft_text=#{draftText},image_code=#{imageCode},return_reason=#{returnReason},
            reviewer=#{reviewer},updated_at=#{updatedAt}
        WHERE order_id=#{orderId} AND revision=#{revision}-1
        """)
    int updateTask(Task task);
}
