-- Замечание с пары 04.12: у трапа и других основных операций не было понятного кода задержки,
-- код приходилось искать в списке. Теперь у каждой операции есть код по умолчанию,
-- он подставляется в окно выбора кода (ФТ-35). Пользователь может выбрать другой.

ALTER TABLE ref.operation ADD COLUMN default_delay_code_id int REFERENCES ref.delay_code (id);

-- названия кодов, по которым видно, к какой операции они относятся
UPDATE ref.delay_code SET name = 'Посадка и высадка пассажиров' WHERE code = '15' AND is_active;
UPDATE ref.delay_code SET name = 'Трап и оборудование обслуживания (водовоз, ассенизатор)' WHERE code = '34' AND is_active;

INSERT INTO ref.delay_code (code, name)
SELECT '39', 'Техническое оборудование (наземное питание, буксир)'
WHERE NOT EXISTS (SELECT 1 FROM ref.delay_code WHERE code = '39' AND is_active);

UPDATE ref.operation o SET default_delay_code_id = dc.id
FROM (VALUES ('STAIRS', '34'), ('DEBOARD', '15'), ('UNLOAD', '32'), ('INSPECT', '41'), ('WATER', '34'),
             ('FUEL', '36'), ('CLEAN', '35'), ('CATERING', '37'), ('LOAD', '32'), ('BOARD', '15'),
             ('DEICE', '75'), ('CLOSE', '34')) AS v (op, code)
JOIN ref.delay_code dc ON dc.code = v.code AND dc.is_active
WHERE o.code = v.op AND o.is_active;
