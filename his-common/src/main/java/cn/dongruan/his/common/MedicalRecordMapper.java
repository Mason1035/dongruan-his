package cn.dongruan.his.common;

import static cn.dongruan.his.common.Domain.*;
import java.time.*;
import java.util.*;
import org.apache.ibatis.annotations.*;

@Mapper
public interface MedicalRecordMapper {
    @Select("""
        SELECT n.register_id,n.complaint,n.history,n.allergy,n.diagnosis,n.advice,n.revision,
               n.updated_at,n.confirmed_at,v.details FROM medical_record n
        LEFT JOIN clinical_note_version v ON v.register_id=n.register_id AND v.revision=n.revision
        WHERE n.register_id=#{id}
        """)
    Note note(long id);

    // Every caller holds the visit lock. A first edit after upgrade archives the imported edition too.
    @Insert("""
        INSERT INTO clinical_note_version(register_id,revision,actor,complaint,history,allergy,diagnosis,
            advice,updated_at,confirmed_at,details)
        SELECT n.register_id,n.revision,#{actor},n.complaint,n.history,n.allergy,n.diagnosis,
            n.advice,n.updated_at,n.confirmed_at,#{details}
        FROM medical_record n
        LEFT JOIN clinical_note_version x ON x.register_id=n.register_id AND x.revision=n.revision
        WHERE n.register_id=#{id} AND x.register_id IS NULL
        """)
    void snapshot(long id, String actor, ChartFields details);

    record Edition(long registerId, String complaint, String history, String allergy, String diagnosis,
                   String advice, int revision, LocalDateTime updatedAt, LocalDateTime confirmedAt,
                   ChartFields details, String actor) {}
    @Select("""
        SELECT register_id, complaint, history, allergy, diagnosis, advice, revision, updated_at, confirmed_at,
               details, actor FROM clinical_note_version WHERE register_id=#{id} ORDER BY revision DESC
        """)
    List<Edition> editions(long id);

    @Insert("""
        INSERT INTO medical_record(register_id,complaint,history,allergy,diagnosis,advice,revision,updated_at)
        VALUES(#{registerId},#{complaint},#{history},#{allergy},#{diagnosis},#{advice},#{revision},#{updatedAt})
        """)
    void addNote(Note n);

    @Update("""
        UPDATE medical_record SET complaint=#{complaint}, history=#{history}, allergy=#{allergy},
        diagnosis=#{diagnosis}, advice=#{advice},revision=#{revision},updated_at=#{updatedAt},confirmed_at=NULL
        WHERE register_id=#{registerId} AND revision=#{revision}-1
        """)
    int updateNote(Note n);

    @Update("""
        UPDATE medical_record SET confirmed_at=#{now},updated_at=#{now},revision=revision+1
        WHERE register_id=#{id} AND revision=#{revision} AND confirmed_at IS NULL
        """)
    int confirm(long id, int revision, LocalDateTime now);
}
