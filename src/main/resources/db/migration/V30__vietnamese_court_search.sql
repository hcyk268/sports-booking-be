CREATE FUNCTION court_search_text(value text) RETURNS text
LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE
AS $$
    SELECT btrim(regexp_replace(
        translate(lower(normalize(value, NFC)),
            'àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđ',
            'aaaaaaaaaaaaaaaaaeeeeeeeeeeeiiiiiooooooooooooooooouuuuuuuuuuuyyyyyd'),
        '[[:space:]]+', ' ', 'g'));
$$;

CREATE FUNCTION court_city_key(value text) RETURNS text
LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE
AS $$
    SELECT CASE regexp_replace(court_search_text(value), '[[:space:].-]', '', 'g')
        WHEN 'hanoi' THEN 'ha noi'
        WHEN 'tphanoi' THEN 'ha noi'
        WHEN 'hochiminh' THEN 'ho chi minh'
        WHEN 'tphochiminh' THEN 'ho chi minh'
        WHEN 'tphcm' THEN 'ho chi minh'
        WHEN 'hcm' THEN 'ho chi minh'
        WHEN 'saigon' THEN 'ho chi minh'
        ELSE court_search_text(value)
    END;
$$;
