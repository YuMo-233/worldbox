import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from train import aggregate_training_slices, load_training_slices, save_training_slices


class TrainingSlicesTest(unittest.TestCase):
    def checkpoint(self, directory, step):
        checkpoint = Path(directory) / f"checkpoint-{step}"
        checkpoint.mkdir()
        (checkpoint / "trainer_state.json").write_text(
            json.dumps({"global_step": step}), encoding="utf-8",
        )
        return checkpoint

    def test_resume_counts_every_slice_and_uses_the_highest_peak(self):
        with TemporaryDirectory() as directory:
            start, slices = load_training_slices(None)
            slices.append({
                "start_step": start, "end_step": 5, "seconds": 8.0,
                "peak_cuda_allocated_bytes": 100, "peak_cuda_reserved_bytes": 120,
            })
            first = self.checkpoint(directory, 5)
            save_training_slices(first, slices)

            start, slices = load_training_slices(first)
            slices.append({
                "start_step": start, "end_step": 9, "seconds": 4.0,
                "peak_cuda_allocated_bytes": 80, "peak_cuda_reserved_bytes": 130,
            })
            second = self.checkpoint(directory, 9)
            save_training_slices(second, slices)
            self.assertEqual(len(load_training_slices(first)[1]), 1)

            start, slices = load_training_slices(second)
            slices.append({
                "start_step": start, "end_step": 12, "seconds": 3.0,
                "peak_cuda_allocated_bytes": 70, "peak_cuda_reserved_bytes": 90,
            })
            metrics = aggregate_training_slices(slices, {"train_runtime": 3.0}, use_cuda=True)

        summary = metrics["training_slices"]
        self.assertEqual(summary["segments"], slices)
        self.assertEqual(summary["completed_steps"], 12)
        self.assertEqual(summary["recorded_steps"], 12)
        self.assertEqual(summary["unrecorded_steps"], 0)
        self.assertEqual(summary["total_seconds"], 15.0)
        self.assertEqual(metrics["train"]["train_runtime"], 15.0)
        self.assertEqual(metrics["train"]["train_steps_per_second"], 0.8)
        self.assertEqual(metrics["peak_cuda_allocated_bytes"], 100)
        self.assertEqual(metrics["peak_cuda_reserved_bytes"], 130)

    def test_legacy_checkpoint_keeps_unknown_totals_across_resumes(self):
        with TemporaryDirectory() as directory:
            start, slices = load_training_slices(self.checkpoint(directory, 9))
            slices.append({
                "start_step": start, "end_step": 10, "seconds": 1.0,
                "peak_cuda_allocated_bytes": 70, "peak_cuda_reserved_bytes": 90,
            })
            checkpoint = self.checkpoint(directory, 10)
            save_training_slices(checkpoint, slices)
            start, slices = load_training_slices(checkpoint)
            slices.append({
                "start_step": start, "end_step": 12, "seconds": 2.0,
                "peak_cuda_allocated_bytes": 60, "peak_cuda_reserved_bytes": 100,
            })
        metrics = aggregate_training_slices(slices, {"train_runtime": 2.0}, use_cuda=True)

        summary = metrics["training_slices"]
        self.assertEqual(summary["completed_steps"], 12)
        self.assertEqual(summary["recorded_steps"], 3)
        self.assertEqual(summary["unrecorded_steps"], 9)
        self.assertEqual(summary["recorded_seconds"], 3.0)
        self.assertEqual(summary["recorded_peak_cuda_allocated_bytes"], 70)
        self.assertEqual(summary["recorded_peak_cuda_reserved_bytes"], 100)
        self.assertEqual(summary["total_seconds"], "unknown")
        for key in ("train_runtime", "train_steps_per_second", "train_samples_per_second", "train_loss"):
            self.assertEqual(metrics["train"][key], "unknown")
        self.assertEqual(metrics["peak_cuda_allocated_bytes"], "unknown")
        self.assertEqual(metrics["peak_cuda_reserved_bytes"], "unknown")

    def test_unsliced_cpu_training_preserves_loss_and_sample_throughput(self):
        slices = [{"start_step": 0, "end_step": 3, "seconds": 2.0}]
        trainer_metrics = {"train_runtime": 2.0, "train_loss": 0.5, "train_samples_per_second": 4.0}
        metrics = aggregate_training_slices(slices, trainer_metrics, use_cuda=False)

        self.assertEqual(metrics["train"], {**trainer_metrics, "train_steps_per_second": 1.5})
        self.assertNotIn("peak_cuda_allocated_bytes", metrics)
        self.assertNotIn("peak_cuda_reserved_bytes", metrics)

    def test_history_must_match_the_checkpoint_step(self):
        with TemporaryDirectory() as directory:
            checkpoint = self.checkpoint(directory, 12)
            save_training_slices(checkpoint, [{"start_step": 0, "end_step": 9, "seconds": 2.0}])
            with self.assertRaisesRegex(ValueError, "do not reach checkpoint step 12"):
                load_training_slices(checkpoint)


if __name__ == "__main__":
    unittest.main()
